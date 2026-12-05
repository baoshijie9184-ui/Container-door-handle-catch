"""
mem0 记忆服务 - FastAPI + native Mem0 Qdrant + BGE-M3
为智能助手提供用户长期记忆能力
"""

import os
import sys
import logging
import hmac
import json
import re
import stat
import threading
import asyncio
from functools import wraps
from pathlib import Path
from typing import Any, Optional, Literal
from contextlib import asynccontextmanager, contextmanager
from urllib.parse import urlsplit

from fastapi import FastAPI, HTTPException, Request, Header
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field, field_validator
try:
    from .write_receipts import MemoryWriter, ReceiptError, BRIDGE_PROTOCOL
    from .lifecycle import GovernedVectorStore, memory_digest
    from .embedding_config import (embedder_config, configure_runtime as configure_embedding_runtime,
                                   profile as embedding_profile, FREE_PROFILE, COLLECTION as BGE_COLLECTION)
    from .qdrant_store import qdrant_config, admit_collection, persist_storage_floor, vector_identity, GENERATION, PREPROCESSING
except ImportError:  # The image and direct file entry load main as a top-level module.
    from write_receipts import MemoryWriter, ReceiptError, BRIDGE_PROTOCOL
    from lifecycle import GovernedVectorStore, memory_digest
    from embedding_config import (embedder_config, configure_runtime as configure_embedding_runtime,
                                  profile as embedding_profile, FREE_PROFILE, COLLECTION as BGE_COLLECTION)
    from qdrant_store import qdrant_config, admit_collection, persist_storage_floor, vector_identity, GENERATION, PREPROCESSING
if __name__ == "__main__" and not __package__:
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
if __package__ or __name__ == "__main__":
    from python.shared.runtime_telemetry import RuntimeTelemetry
else:
    from runtime_telemetry import RuntimeTelemetry

# Runtime settings are injected by the ECS deployment. Never load a workstation .env.

# 优先加载指定的本地 Mem0 源码仓库，便于与项目内的服务封装联调。
mem0_source_path = os.getenv("MEM0_SOURCE_PATH")
if mem0_source_path and mem0_source_path not in sys.path:
    sys.path.insert(0, mem0_source_path)

# 配置日志
logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)


class PrivateMemoryLogFilter(logging.Filter):
    """原生 Mem0 会在 INFO 和异常中输出正文，桥接层只保留级别。"""
    def filter(self, record):
        record.msg = "Mem0 internal operation (%s)"
        record.args = (record.levelname,)
        record.exc_info = None
        record.exc_text = None
        record.stack_info = None
        return True


logging.getLogger("mem0.memory.main").addFilter(PrivateMemoryLogFilter())

# mem0 实例（延迟初始化）
memory_instance = None
# 当前本地桥接使用单进程；将人工更新、删除和自动提炼串行化。
memory_write_lock = threading.Lock()
memory_writer = None
model_configuration = None
telemetry = None


@contextmanager
def memory_write_slot():
    # Do not park every FastAPI worker behind a long extraction, which would block reads again.
    if not memory_write_lock.acquire(blocking=False):
        raise HTTPException(status_code=503, detail="Memory write busy; operation not started", headers={"Retry-After": "2"})
    try:
        yield
    finally:
        memory_write_lock.release()


def trace_memory(operation):
    """Trace capability boundaries without recording memory/prompt/provider payloads."""
    def decorate(function):
        @wraps(function)
        def traced(*args, **kwargs):
            if telemetry is None:
                return function(*args, **kwargs)
            request = args[0] if args else kwargs.get("request")
            attributes = {"owner.id": getattr(request, "user_id", None), "session.id": getattr(request, "run_id", None)}
            with telemetry.span(operation, attributes=attributes) as span:
                try:
                    result = function(*args, **kwargs)
                    data = result.get("data") if isinstance(result, dict) else getattr(result, "data", None)
                    outcome = "pending" if isinstance(data, dict) and data.get("status") in ("PENDING", "RUNNING", "NEEDS_REVIEW") else "success"
                    span.set_outcome(outcome)
                    return result
                except Exception:
                    span.set_outcome("error")
                    raise
        return traced
    return decorate


def required_env(name: str) -> str:
    """读取必需环境变量，避免把 API Key 写进源码。"""
    value = os.getenv(name)
    if not value:
        raise RuntimeError(f"Missing required environment variable: {name}")
    return value


def llm_transport_url(provider, original):
    """Route frozen provider identity through this deployment's optional gateway."""
    gateway = os.getenv("MEM0_MODEL_GATEWAY_BASE_URL", "").strip()
    if not gateway:
        return original
    try:
        target, origin = urlsplit(gateway), urlsplit(original)
        valid = (provider in ("dashscope", "deepseek", "openai", "gemini")
                 and target.scheme in ("http", "https") and target.hostname
                 and not target.username and not target.password and not target.query and not target.fragment
                 and target.path in ("", "/") and origin.scheme in ("http", "https") and origin.hostname
                 and not origin.username and not origin.password and not origin.query and not origin.fragment)
        if not valid:
            raise ValueError()
        return gateway.rstrip("/") + "/llm/" + provider + origin.path
    except (TypeError, ValueError):
        raise ValueError("Invalid deployment LLM gateway transport") from None


def memory_collection_name(settings=None):
    """An isolated acceptance namespace requires one exact, explicitly admitted project."""
    settings = os.environ if settings is None else settings
    keys = ("DOORHANDLE_RUNTIME_ACCEPTANCE", "DOORHANDLE_RUNTIME_PROJECT", "MEM0_RUNTIME_TEST_COLLECTION")
    if not any(key in settings for key in keys):
        collection = settings.get("MEM0_QDRANT_COLLECTION") or (BGE_COLLECTION if embedding_profile(settings) == FREE_PROFILE else "doorhandle_memories_explicit_test")
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", collection):
            raise ValueError("Invalid memory Qdrant collection")
        return collection
    switch, project, collection = (settings.get(key) for key in keys)
    match = re.fullmatch(r"doorhandle-rehearsal-([a-f0-9]{12})", project) if isinstance(project, str) else None
    if switch != "true" or match is None or collection != "doorhandle_runtime_test_" + match[1]:
        raise ValueError("Invalid controlled memory acceptance collection")
    return collection


def memory_provider_urls():
    return {"dashscope": os.getenv("DASHSCOPE_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
            "deepseek": os.getenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com"),
            "gemini": os.getenv("GEMINI_BASE_URL", "https://generativelanguage.googleapis.com")}


def environment_llm_key(provider):
    if provider != "gemini" or not os.getenv("GEMINI_API_KEY_FILE"):
        return required_env(provider.upper() + "_API_KEY")
    path = Path(os.environ["GEMINI_API_KEY_FILE"])
    if os.getenv("GEMINI_API_KEY") or not path.is_absolute() or path.resolve(strict=True) != path:
        raise ValueError("Configure a single canonical Gemini credential source")
    descriptor = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(descriptor, "rb") as stream:
        info = os.fstat(stream.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_mode & 0o037 or not 1 <= info.st_size <= 4096:
            raise ValueError("Invalid Gemini credential file")
        key = stream.read(4097).decode("utf-8").strip()
    if not key or any(c.isspace() for c in key):
        raise ValueError("Invalid Gemini credential")
    return key


def memory_llm_options(provider, model, api_key, base_url):
    url = llm_transport_url(provider, base_url)
    if provider == "gemini":
        url = url.rstrip("/") + "/v1beta/openai"
    options = {"model": model, "api_key": api_key, "openai_base_url": url}
    if model.rsplit("/", 1)[-1] in {"kimi-k3", "kimi-k2.7-code"}:
        options.update(temperature=1.0, top_p=0.95)
    return options


CHINESE_MEMORY_INSTRUCTIONS = (
    "所有提炼保存的长期记忆必须使用简洁、自然的简体中文表述；"
    "保留原始任务编号、型号、城市名与专有名词（如 JC-294、YOLO、agent-reach 等），"
    "不要将中文对话翻译成英文保存。"
)


def get_memory_config():
    """构建 mem0 配置"""
    collection = memory_collection_name()
    llm_model = os.getenv("MEM0_LLM_MODEL") or os.getenv("DASHSCOPE_MODEL", "kimi-k3")
    provider, model = llm_model.split(":", 1) if ":" in llm_model else ("dashscope", llm_model)
    urls = memory_provider_urls()
    if provider not in urls or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]{0,127}", model):
        raise ValueError("Invalid memory extraction model")
    embedding = embedder_config()
    vector = qdrant_config(collection)

    config = {
        "llm": {
            "provider": "openai",
            "config": memory_llm_options(provider, model, environment_llm_key(provider), urls[provider])
        },
        "embedder": {
            "provider": "openai",
            "config": embedding
        },
        "vector_store": {
            "provider": "qdrant",
            "config": vector
        }
    }
    # History/receipts/configuration still require one persistent single-writer SQLite volume.
    storage = Path(os.getenv("MEM0_DATA_DIR", "/data"))
    config["history_db_path"] = str(storage / "history.db")
    config["custom_instructions"] = CHINESE_MEMORY_INSTRUCTIONS
    return config


def bounded_setting(name, default, minimum, maximum):
    value = float(os.getenv(name, str(default)))
    if not minimum <= value <= maximum:
        raise ValueError("Invalid memory service timing configuration")
    return value


def configure_llm_provider(llm):
    extraction_timeout = bounded_setting("MEM0_EXTRACTION_TIMEOUT_SECONDS", 30, 0.1, 120)
    llm.client = llm.client.with_options(timeout=extraction_timeout, max_retries=0)
    model = str(getattr(getattr(llm, "config", None), "model", "")).lower().rsplit("/", 1)[-1]
    if model.startswith("qwen3.8-") and not getattr(llm.generate_response, "_doorhandle_json_mode", False):
        # These configured mixed-mode models need non-thinking JSON extraction.
        # Pass the option through the native SDK; never retry a previous write.
        original = llm.generate_response
        def generate_response(*args, **kwargs):
            extra = kwargs.pop("extra_body", None)
            if extra is not None and not isinstance(extra, dict):
                raise ValueError("Invalid provider options")
            return original(*args, **kwargs, extra_body={**(extra or {}), "enable_thinking": False})
        generate_response._doorhandle_json_mode = True
        llm.generate_response = generate_response
    return llm


def configure_provider_timeouts(memory):
    # The pinned Mem0 constructor does not forward a timeout to its OpenAI clients.
    timeout = bounded_setting("MEM0_PROVIDER_TIMEOUT_SECONDS", 15, 0.1, 120)
    configure_llm_provider(memory.llm)
    memory.embedding_model.client = memory.embedding_model.client.with_options(timeout=timeout, max_retries=0)


@asynccontextmanager
async def lifespan(app: FastAPI):
    """应用生命周期管理"""
    global memory_instance, memory_writer, model_configuration, telemetry
    telemetry = RuntimeTelemetry.from_env("doorhandle-mem0", default_metrics_port=9465)
    logger.info("正在初始化 mem0 记忆服务...")
    writer = None
    try:
        data_dir = os.getenv("MEM0_DATA_DIR", "")
        if not data_dir or not Path(data_dir).is_absolute():
            raise ValueError("Persistent absolute ECS MEM0_DATA_DIR is required")
        directory = Path(data_dir) / "bridge_receipts"
        writer = MemoryWriter(directory, lambda: memory_instance, memory_write_lock,
                                     response_wait=bounded_setting("MEM0_WRITE_RESPONSE_SECONDS", 3, 0.01, 4),
                                     operation_seconds=bounded_setting("MEM0_WRITE_REVIEW_SECONDS", 120, 1, 1800))
        from mem0 import Memory
        config = get_memory_config()
        if not os.getenv("MEM0_DATA_DIR") or not Path(os.environ["MEM0_DATA_DIR"]).is_absolute():
            raise ValueError("Persistent absolute ECS MEM0_DATA_DIR is required")
        storage = Path(os.environ["MEM0_DATA_DIR"])
        if not (storage / "vector-space.json").exists() and ((storage / "history.db").exists() or (storage / "chroma" / "chroma.sqlite3").exists()):
            raise ValueError("Legacy memory volume requires verified Qdrant migration before runtime activation")
        admit_collection(config["vector_store"]["config"])
        persist_storage_floor(storage, memory_collection_name(), vector_identity())
        memory_instance = Memory.from_config(config)
        configure_provider_timeouts(memory_instance)
        configure_embedding_runtime(memory_instance)
        cleanup_interval = bounded_setting("MEM0_CLEANUP_INTERVAL_SECONDS", 60, 10, 3600)
        memory_instance.vector_store = GovernedVectorStore(memory_instance.vector_store, writer.lifecycle)
        if os.getenv("MODEL_CONFIG_ENABLED", "false").lower() == "true":
            try:
                from .model_config import LlmConfigurationStore
            except ImportError:
                from model_config import LlmConfigurationStore
            model_configuration = LlmConfigurationStore(
                directory.parent / "model_configuration", required_env("MODEL_CONFIG_MASTER_KEY_FILE"),
                memory_provider_urls(),
                lambda: memory_instance, memory_write_lock, create_configured_llm)
            model_configuration.guard_environment(config["llm"]["config"]["api_key"])
            model_configuration.restore()
        memory_writer = writer
        telemetry.set_ready(True)
        logger.info("mem0 记忆服务初始化完成")
    except Exception as e:
        if writer is not None:
            writer.close(wait=False)
        telemetry.close(timeout_seconds=3)
        telemetry = None
        logger.error("mem0 初始化失败: %s", type(e).__name__)
        raise

    async def cleanup_loop():
        while True:
            await asyncio.sleep(cleanup_interval)
            writer.schedule_cleanup()

    cleaner = asyncio.create_task(cleanup_loop()) if os.getenv("MEM0_LIFECYCLE_CLEANUP_ENABLED", "true").lower() == "true" else None
    try:
        yield
    finally:
        if cleaner:
            cleaner.cancel()
            try:
                await cleaner
            except asyncio.CancelledError:
                pass
        writer.close(wait=False)
        if memory_writer is writer:
            memory_writer = None
        model_configuration = None
        if telemetry is not None:
            telemetry.set_ready(False)
            telemetry.close(timeout_seconds=3)
            telemetry = None
        logger.info("mem0 记忆服务关闭")


app = FastAPI(
    title="DoorHandleCatch 记忆服务",
    description="基于 mem0 的用户长期记忆服务",
    version="1.0.0",
    lifespan=lifespan,
)


@app.middleware("http")
async def authenticate_memory_bridge(request: Request, call_next):
    if request.url.path.startswith(("/memories", "/internal/model-config", "/internal/embeddings")):
        token = os.getenv("MEM0_BRIDGE_TOKEN", "")
        if not token:
            return JSONResponse(status_code=503, content={"detail": "Memory bridge authentication is not configured"})
        if not hmac.compare_digest(request.headers.get("x-doorhandle-memory-token", "").encode("utf-8"), token.encode("utf-8")):
            return JSONResponse(status_code=401, content={"detail": "Memory bridge authentication required"})
    return await call_next(request)


class InternalEmbeddingRequest(BaseModel):
    app_id: Literal["doorhandlecatch"]
    purpose: Literal["SYSTEM_RAG", "KNOWLEDGE", "EXPERIENCE"]
    user_id: str = Field(..., pattern=r"^doorhandlecatch:(?:system|user:[1-9][0-9]*)$")
    request_id: str = Field(..., pattern=r"^[A-Za-z0-9_-]{8,128}$")
    texts: list[str] = Field(..., min_length=1, max_length=64, repr=False)

    @field_validator("texts")
    @classmethod
    def validate_texts(cls, texts):
        if any(not text.strip() or len(text.encode("utf-8")) > 8000 for text in texts):
            raise ValueError("Embedding input exceeds its UTF-8 bound")
        return texts


@app.post("/internal/embeddings")
def internal_embeddings(request: InternalEmbeddingRequest, http_request: Request):
    if memory_instance is None or (request.user_id == "doorhandlecatch:system" and request.purpose != "SYSTEM_RAG"):
        raise HTTPException(503, "Embedding capability is unavailable")
    try:
        # Same model object/client/rate slot as Mem0; there is no second provider key or fallback.
        with telemetry.span("embedding.request", attributes={"owner.id": request.user_id}, headers=http_request.headers, trusted_parent=True) as span:
            texts = [text.replace("\n", " ") for text in request.texts]
            embedder = memory_instance.embedding_model
            vectors = embedder.embed_batch(texts) if hasattr(embedder, "embed_batch") else [embedder.embed(text) for text in texts]
            identity = vector_identity()
            dimensions = identity["doorhandle_dimensions"]
            import math
            if len(vectors) != len(texts) or any(len(v) != dimensions or not any(v) or
                    any(type(x) not in (float, int) or not math.isfinite(x) for x in v) for v in vectors):
                raise ValueError("Embedding vector identity mismatch")
            span.set_outcome("success")
            return {"schemaVersion": 1, "request_id": request.request_id, "profile": embedding_profile(),
                    "provider": "siliconflow" if embedding_profile() == FREE_PROFILE else "explicit-openai-compatible",
                    "model": identity["doorhandle_model"], "dimensions": dimensions,
                    "preprocessing": PREPROCESSING, "input_count": len(texts), "vectors": vectors}
    except Exception:
        raise HTTPException(503, "Embedding capability is temporarily unavailable") from None


def create_configured_llm(data):
    from mem0.utils.factory import LlmFactory
    config = memory_llm_options(data.get("provider", "dashscope"), data["model"], data["api_key"], data["base_url"])
    llm = LlmFactory.create("openai", config)
    return configure_llm_provider(llm)


class PrepareModelConfiguration(BaseModel):
    revision: int = Field(..., ge=1, le=9223372036854775807)
    envelope: str = Field(..., min_length=40, max_length=20000, repr=False)


class ApplyModelConfiguration(BaseModel):
    revision: int = Field(..., ge=1, le=9223372036854775807)


class RevokeModelCredential(BaseModel):
    fingerprint: str = Field(..., pattern=r"^[a-f0-9]{64}$")


def config_operation(action):
    if model_configuration is None:
        raise HTTPException(503, "Memory model configuration is disabled")
    try:
        return action(model_configuration)
    except ReceiptError as error:
        raise HTTPException(error.status, error.detail) from None
    except Exception:
        raise HTTPException(503, "Memory model configuration result needs verification") from None


@app.post("/internal/model-config/prepare")
def prepare_model_configuration(request: PrepareModelConfiguration):
    config_operation(lambda store: store.prepare(request.revision, request.envelope))
    return {"status": "PREPARED", "revision": request.revision}


@app.post("/internal/model-config/apply")
def apply_model_configuration(request: ApplyModelConfiguration):
    config_operation(lambda store: store.apply(request.revision))
    return {"status": "APPLIED", "revision": request.revision}


@app.get("/internal/model-config/status")
def model_configuration_status():
    return {"revision": config_operation(lambda store: store.applied_revision())}


@app.post("/internal/model-config/revoke")
def revoke_model_credential(request: RevokeModelCredential):
    config_operation(lambda store: store.revoke(request.fingerprint))
    return {"status": "REVOKED"}


class OwnedMemoryListRequest(BaseModel):
    user_id: str = Field(..., pattern=r"^doorhandlecatch:user:[1-9][0-9]*$")
    app_id: Literal["doorhandlecatch"]
    limit: int = Field(50, ge=1, le=100)
    offset: int = Field(0, ge=0, le=2147483546)


class CleanupReviewPageRequest(BaseModel):
    user_id: str = Field(..., pattern=r"^doorhandlecatch:user:[1-9][0-9]*$")
    app_id: Literal["doorhandlecatch"]
    limit: int = Field(20, ge=1, le=50)
    before: str | None = Field(None, pattern=r"^[A-Za-z0-9_-]{1,64}$")


class OwnedMemoryGetRequest(BaseModel):
    user_id: str = Field(..., pattern=r"^doorhandlecatch:user:[1-9][0-9]*$")
    app_id: Literal["doorhandlecatch"]
    memory_id: str = Field(..., pattern=r"^[A-Za-z0-9_-]{1,64}$")


class OwnedMemoryDeleteRequest(OwnedMemoryGetRequest):
    expected_digest: str = Field(..., pattern=r"^[a-f0-9]{64}$")


class OwnedMemoryUpdateRequest(OwnedMemoryDeleteRequest):
    memory: str = Field(..., min_length=1, max_length=4000)

    @field_validator("memory")
    @classmethod
    def validate_content(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("Memory text cannot be blank")
        return value.strip()


def public_memory_item(row: dict, protocol="0") -> dict:
    result={"id": row["id"], "memory": row.get("memory", ""), "sourceSessionId": row.get("run_id"),
            "createdAt": row.get("created_at"), "updatedAt": row.get("updated_at"), "digest": memory_digest(row)}
    if protocol == "2":
        result["lifecycle"] = lifecycle_store().public(row.get("user_id"), row.get("agent_id"), row["id"])
    return result


def lifecycle_store():
    if memory_writer is None:
        raise HTTPException(503, "Memory lifecycle storage is unavailable")
    return memory_writer.lifecycle


class StartReview(OwnedMemoryDeleteRequest):
    request_id: str = Field(..., pattern=r'^[A-Za-z0-9_-]{1,64}$')
    expected_revision: int = Field(..., ge=0, le=2147483646)


class GetReview(BaseModel):
    user_id: str = Field(..., pattern=r'^doorhandlecatch:user:[1-9][0-9]*$')
    app_id: Literal['doorhandlecatch']
    request_id: str = Field(..., pattern=r'^[A-Za-z0-9_-]{1,64}$')


class ResolveReview(GetReview):
    decision_id: str = Field(..., pattern=r'^[A-Za-z0-9_-]{1,64}$')
    expected_revision: int = Field(..., ge=1, le=2147483646)
    candidate_id: str = Field(..., pattern=r'^[A-Za-z0-9_-]{1,64}$')
    choice: Literal['KEEP_SOURCE','KEEP_CANDIDATE','KEEP_BOTH']


def review_projection(row):
    return public_memory_item(row, '2')


@app.post('/memories/reviews/start')
def start_review(request: StartReview):
    try:
        if os.getenv('MEM0_DUPLICATE_REVIEW_ENABLED','true').lower()!='true':raise HTTPException(503,'New memory reviews are disabled; operation not started')
        lifecycle_store()
        if memory_writer.reviews.row(request.user_id,request.app_id,request.request_id) is None:
            check_owned_version(request)
            if lifecycle_store().public(request.user_id,request.app_id,request.memory_id)['revision']!=request.expected_revision or not lifecycle_store().allowed(request.user_id,request.app_id,request.memory_id):
                raise HTTPException(409,'Memory lifecycle changed; read again')
        result=memory_writer.submit_review(request.user_id,request.app_id,request.request_id,request.memory_id,request.expected_digest,request.expected_revision,review_projection)
        return JSONResponse(status_code=202 if result['status']=='RUNNING' else 200,content={'code':202 if result['status']=='RUNNING' else 200,'data':result})
    except ReceiptError as error:raise HTTPException(error.status,error.detail)
    except HTTPException:raise
    except Exception:raise HTTPException(503,'Memory review result needs verification')


@app.post('/memories/reviews/get')
def get_review(request: GetReview):
    try:
        lifecycle_store()
        return {'code':200,'data':memory_writer.reviews.public(memory_instance,request.user_id,request.app_id,request.request_id,review_projection)}
    except ReceiptError as error:raise HTTPException(error.status,error.detail)
    except HTTPException:raise
    except Exception:raise HTTPException(503,'Memory review is unavailable')


@app.post('/memories/reviews/list')
def list_reviews(request: OwnedMemoryListRequest):
    try:
        lifecycle_store()
        return {'code':200,'data':memory_writer.reviews.history(request.user_id,request.app_id)}
    except HTTPException:raise
    except Exception:raise HTTPException(503,'Memory review history is unavailable')


@app.post('/memories/reviews/resolve')
def resolve_review(request: ResolveReview):
    try:
        lifecycle_store()
        with memory_write_slot():
            memory_writer.reviews.resolve(memory_instance,request.user_id,request.app_id,request.request_id,request.decision_id,request.expected_revision,request.candidate_id,request.choice)
        return {'code':200,'data':memory_writer.reviews.public(memory_instance,request.user_id,request.app_id,request.request_id,review_projection)}
    except ReceiptError as error:raise HTTPException(error.status,error.detail)
    except HTTPException:raise
    except Exception:raise HTTPException(503,'Memory review decision needs verification; not replayed')


class OwnedLifecycleRequest(OwnedMemoryDeleteRequest):
    expected_revision: int = Field(..., ge=0, le=2147483646)
    state: Literal["ACTIVE", "EXCLUDED"]
    expires_at: Optional[str] = Field(None, max_length=50)
    auto_delete: bool = False

    @field_validator("expires_at")
    @classmethod
    def validate_expiry(cls, value):
        if value is None:
            return None
        from datetime import datetime, timedelta
        try:
            date = datetime.fromisoformat(value.replace("Z", "+00:00"))
            if date.tzinfo is None or not datetime.now(date.tzinfo) < date <= datetime.now(date.tzinfo) + timedelta(days=3650):
                raise ValueError()
        except (ValueError, TypeError):
            raise ValueError("Memory expiry must be a future date with timezone within ten years")
        from datetime import timezone
        return date.astimezone(timezone(timedelta(hours=8))).isoformat(timespec="microseconds")


@app.post("/memories/owned/lifecycle")
def change_memory_lifecycle(request: OwnedLifecycleRequest):
    try:
        if request.auto_delete and request.expires_at is None:
            raise HTTPException(422, "Automatic removal requires a confirmed expiry")
        with memory_write_slot():
            current = check_owned_version(request)
            result = lifecycle_store().change(request.user_id, request.app_id, current["id"], request.expected_revision,
                                            request.expected_digest, request.state, request.expires_at, request.auto_delete)
        return {"code": 200, "data": result}
    except ReceiptError as error:
        raise HTTPException(error.status, error.detail)
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Memory lifecycle result needs verification")


@app.post("/memories/lifecycle/list")
def list_memory_lifecycle(request: OwnedMemoryListRequest):
    try:
        return {"code": 200, "data": lifecycle_store().history(request.user_id, request.app_id)}
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Memory lifecycle history is unavailable")


@app.post("/memories/lifecycle/needs-review")
def list_memory_cleanup_reviews(request: CleanupReviewPageRequest):
    try:
        return {"code": 200, "data": lifecycle_store().needs_review(request.user_id, request.app_id, request.limit, request.before)}
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Memory cleanup reviews are unavailable")


@app.post("/memories/lifecycle/verify")
def verify_memory_cleanup(request: OwnedMemoryGetRequest):
    try:
        with memory_write_slot():
            result = lifecycle_store().verify(memory_instance, request.user_id, request.app_id, request.memory_id)
        return {"code": 200, "data": result}
    except ReceiptError as error:
        raise HTTPException(error.status, error.detail)
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Memory cleanup outcome needs verification")


@app.post("/memories/owned/get")
@trace_memory("mem0.search")
def get_owned_memory(request: OwnedMemoryGetRequest, protocol: Literal["0","1","2"] = Header("0", alias="X-Doorhandle-Memory-Protocol")):
    try:
        current = get_owned_record(request)
        return {"code": 200, "data": public_memory_item(current, protocol)}
    except HTTPException:
        raise
    except Exception:
        logger.warning("Owned memory reading failed")
        raise HTTPException(status_code=503, detail="Memory storage is unavailable")


@app.post("/memories/owned/list")
@trace_memory("mem0.search")
def list_owned_memories(request: OwnedMemoryListRequest, protocol: Literal["0","1","2"] = Header("0", alias="X-Doorhandle-Memory-Protocol")):
    try:
        rows = memory_instance.vector_store.owned_page(request.user_id, request.app_id, request.limit + 1, request.offset)
        items = []
        for record in rows[:request.limit]:
            id, payload = record.id, record.payload
            # 再次校验范围，正文始终使用白名单转换，不泄露原始 metadata。
            if payload and payload.get("user_id") == request.user_id and payload.get("agent_id") == request.app_id:
                row = {key: payload.get(key) for key in ("user_id", "agent_id", "run_id", "created_at", "updated_at")}
                row.update(id=id, memory=payload.get("data", ""))
                items.append(public_memory_item(row, protocol))
        has_more = len(rows) > request.limit
        return {"code": 200, "data": {"items": items, "hasMore": has_more, "nextOffset": request.offset + request.limit if has_more else None}}
    except Exception:
        logger.warning("Owned memory listing failed")
        raise HTTPException(status_code=503, detail="Memory storage is unavailable")


@app.post("/memories/owned/delete")
@trace_memory("mem0.delete")
def delete_owned_memory(request: OwnedMemoryDeleteRequest):
    try:
        with memory_write_slot():
            check_owned_version(request)
            memory_instance.delete(request.memory_id)
        return {"code": 200, "data": {"deleted": True}}
    except HTTPException:
        raise
    except Exception:
        logger.warning("Owned memory deletion outcome is unknown")
        raise HTTPException(status_code=503, detail="Deletion outcome needs verification")


def get_owned_record(request: OwnedMemoryGetRequest) -> dict:
    current = memory_instance.get(request.memory_id)
    if not current or current.get("user_id") != request.user_id or current.get("agent_id") != request.app_id:
        raise HTTPException(status_code=404, detail="Memory is unavailable")
    return current


def check_owned_version(request: OwnedMemoryDeleteRequest) -> dict:
    current = get_owned_record(request)
    if not hmac.compare_digest(memory_digest(current), request.expected_digest):
        raise HTTPException(status_code=409, detail="Memory changed; refresh before changing")
    return current


@app.post("/memories/owned/update")
@trace_memory("mem0.update")
def update_owned_memory(request: OwnedMemoryUpdateRequest):
    try:
        with memory_write_slot():
            check_owned_version(request)
            # 原生 update 会重算向量，保持检索正文和索引一致，不调用提炼 LLM。
            # Both the pinned PyPI SDK (data) and local SDK (text) accept the
            # content as their second positional argument. Never retry a write.
            memory_instance.update(request.memory_id, request.memory)
        return {"code": 200, "data": {"updated": True}}
    except HTTPException:
        raise
    except Exception:
        logger.warning("Owned memory update outcome is unknown")
        raise HTTPException(status_code=503, detail="Update outcome needs verification")


# ==================== 数据模型 ====================

class AddMemoryRequest(BaseModel):
    """添加记忆请求"""
    user_id: str = Field(..., pattern=r"^doorhandlecatch:user:[1-9][0-9]*$", max_length=80)
    app_id: Literal["doorhandlecatch"]
    run_id: str = Field(..., min_length=1, max_length=128, description="会话ID")
    content: str = Field(..., min_length=1, max_length=64000, description="记忆内容")
    request_id: Optional[str] = Field(None, pattern=r"^[A-Za-z0-9_-]{1,64}$")
    metadata: Optional[dict] = Field(None, description="元数据")

    @field_validator("metadata")
    @classmethod
    def validate_metadata(cls, value):
        if value is not None and (set(value) - {"source", "timestamp", "turn_id"}
                                  or any(not isinstance(item, (str, int, float, bool)) for item in value.values())
                                  or len(json.dumps(value, ensure_ascii=False)) > 2000):
            raise ValueError("Memory metadata is unsupported")
        return value


class SearchMemoryRequest(BaseModel):
    """搜索记忆请求"""
    user_id: str = Field(..., pattern=r"^doorhandlecatch:user:[1-9][0-9]*$", max_length=80)
    app_id: Literal["doorhandlecatch"]
    run_id: str = Field(..., min_length=1, description="会话ID")
    query: str = Field(..., description="搜索查询")
    top_k: int = Field(5, ge=1, le=20, description="返回数量")
    scope: Literal["SESSION", "ACCOUNT"] = "SESSION"


class MemoryResponse(BaseModel):
    """记忆响应"""
    id: str
    memory: str
    metadata: Optional[dict] = None
    score: Optional[float] = None


class ApiResponse(BaseModel):
    """统一 API 响应"""
    code: int = 200
    message: str = "success"
    data: Optional[Any] = None


# ==================== API 接口 ====================

@app.get("/health")
async def health_check():
    """健康检查"""
    selected = embedding_profile()
    return {"status": "ok", "service": "memory", "memory_protocol": BRIDGE_PROTOCOL, "memory_scopes": ["SESSION", "ACCOUNT"], "governance": True, "owned_edit": True, "owned_pagination": True, "write_receipts": memory_writer is not None, "lifecycle": memory_writer is not None, "bridge_auth_configured": bool(os.getenv("MEM0_BRIDGE_TOKEN")),
            "embedding_profile": selected, "embedding_collection": memory_collection_name(),
            "embedding_dimensions": vector_identity()["doorhandle_dimensions"],
            "embedding_model": vector_identity()["doorhandle_model"], "embedding_preprocessing": PREPROCESSING,
            "vector_backend": "qdrant", "storage_generation": vector_identity()["doorhandle_storage_generation"],
            "vector_id_protocol": "doorhandle-vector-sha256-v8-v1", "history_mode": "single-writer-sqlite"}


@app.post("/memories/add", response_model=ApiResponse)
@trace_memory("mem0.add")
def add_memory(request: AddMemoryRequest):
    """添加记忆"""
    try:
        if memory_writer is None:
            raise HTTPException(503, "Memory receipt storage is unavailable; operation not started", headers={"X-Memory-Operation-Started": "false"})
        result = memory_writer.submit(request.user_id, request.app_id, request.run_id, request.content, request.metadata, request.request_id)
        if result["status"] == "SUCCEEDED":
            return ApiResponse(data={"results": result["results"], "operation": result})
        if result["status"] == "RUNNING":
            if request.request_id is None:
                raise HTTPException(503, "Memory extraction is pending; not replayed", headers={"X-Memory-Operation-Started":"true"})
            return JSONResponse(status_code=202, content={"code": 202, "message": "Memory extraction is running", "data": {"operation": result}})
        return JSONResponse(status_code=409, content={"code": 409, "message": "Memory outcome needs verification; not replayed", "data": {"operation": result}})
    except ReceiptError as error:
        headers = {"Retry-After": "2"} if error.status == 503 else {}
        if error.not_started:
            headers["X-Memory-Operation-Started"] = "false"
        raise HTTPException(error.status, error.detail, headers=headers)
    except HTTPException:
        raise
    except Exception as e:
        logger.warning("添加记忆结果待核对: %s", type(e).__name__)
        raise HTTPException(status_code=503, detail="Memory write outcome needs verification")


class MemoryOperationRequest(BaseModel):
    user_id: str = Field(..., pattern=r"^doorhandlecatch:user:[1-9][0-9]*$", max_length=80)
    app_id: Literal["doorhandlecatch"]
    request_id: str = Field(..., pattern=r"^[A-Za-z0-9_-]{1,64}$")


@app.post("/memories/operations/get", response_model=ApiResponse)
def memory_operation(request: MemoryOperationRequest):
    if memory_writer is None:
        raise HTTPException(503, "Memory receipt storage is unavailable")
    try:
        return ApiResponse(data=memory_writer.receipt(request.user_id, request.app_id, request.request_id))
    except ReceiptError as error:
        raise HTTPException(error.status, error.detail)
    except Exception:
        raise HTTPException(503, "Memory receipt storage is unavailable")


@app.post("/memories/search", response_model=ApiResponse)
@trace_memory("mem0.search")
def search_memories(request: SearchMemoryRequest):
    """搜索记忆"""
    try:
        filters = {"user_id": request.user_id, "agent_id": request.app_id}
        if request.scope == "SESSION":
            filters["run_id"] = request.run_id
        results = memory_instance.search(
            request.query,
            filters=filters,
            top_k=request.top_k,
        )
        memories = []
        for item in (results.get("results") or []):
            if not lifecycle_store().allowed(request.user_id, request.app_id, item.get("id")):
                continue
            memories.append(MemoryResponse(
                id=item.get("id", ""),
                memory=item.get("memory", ""),
                metadata=item.get("metadata"),
                score=item.get("score"),
            ))
        return ApiResponse(data=memories)
    except Exception as e:
        logger.warning("搜索记忆暂不可用: %s", type(e).__name__)
        raise HTTPException(status_code=503, detail="Memory search is unavailable")


@app.get("/memories/{user_id}")
@app.delete("/memories/{memory_id}")
@app.delete("/memories/user/{user_id}")
async def retired_unscoped_operation(user_id: str = "", memory_id: str = ""):
    raise HTTPException(status_code=410, detail="Use authenticated account-scoped memory operations")


if __name__ == "__main__":
    from script.ecs_execution import require_ecs_execution
    require_ecs_execution()
    import uvicorn
    uvicorn.run(app, host="127.0.0.1", port=8081)
