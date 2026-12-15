import base64
import hmac
import io
import json
import math
import os
import signal
import threading
import time
import logging
import re
import tempfile
from pathlib import Path
from datetime import datetime, timezone, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Callable, Dict, List, Optional, Tuple
from urllib.parse import parse_qs, urlsplit

# Runtime settings are injected by the deployment environment, never a working-directory .env.

from kafka_event_models import DetectionTaskCreatedEvent, DetectionTaskFinishedEvent
from kafka_settings import KafkaWorkerSettings
from oss_result_uploader import OssResultUploader
from detection_worker_receipts import (
    MysqlDetectionReceipts, ReceiptPending, ReceiptReclaimable, execute_once,
)
from runtime_telemetry import RuntimeTelemetry

DetectionFunction = Callable[[bytes, float], Tuple[Any, List[Dict[str, Any]]]]
BUSINESS_TIMEZONE = timezone(timedelta(hours=8))
ORIGINAL_IMAGE_SUFFIX = "/Original/images/"
PREVIEW_MAX_BYTES = 10 * 1024 * 1024


SIGNATURE_HEADER = "vision-hmac-v1"


def signature(secret, purpose, payload):
    if len(secret.encode()) < 32:
        raise ValueError("DETECTION_EVENT_KEY requires at least 32 bytes")
    return hmac.digest(secret.encode(), purpose.encode() + b"\0" + payload, "sha256")


def verify_dispatch(secret, payload, headers):
    values = [value for name, value in (headers or []) if name == SIGNATURE_HEADER]
    if len(values) != 1 or not isinstance(values[0], bytes) or not hmac.compare_digest(
            values[0], signature(secret, 'dispatch', payload)):
        raise ValueError("Missing or invalid dispatch signature")


def publish_progress(producer, topic, secret, task, processed, successful, failed):
    payload = json.dumps(dict(schemaVersion=1, taskId=task.task_id, dispatchId=task.dispatch_id,
                              processed=processed, successful=successful, failed=failed),
                         separators=(',', ':')).encode()
    try:
        producer.produce(topic, key=task.task_id.encode(), value=payload,
                         headers=[(SIGNATURE_HEADER, signature(secret, 'progress', payload))],
                         callback=lambda error, _: logging.warning('Progress delivery failed') if error else None)
        producer.poll(0)
    except Exception:
        # Progress is advisory. Never rerun inference because telemetry delivery failed.
        logging.warning('Could not enqueue detection progress')


def start_image_preview(token, detectors, port=9087, revisions=None, receipts=None, secret=None):
    from PIL import Image

    inventory = [{"modelId": model_id, "revision": revisions[model_id][:16]}
                 for model_id in detectors if revisions and model_id in revisions]
    slots = threading.BoundedSemaphore(2)
    authorization = f"Bearer {token}".encode("utf-8")

    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            self.request.settimeout(10)
            super().setup()

        def log_message(self, *_args):
            pass

        def respond(self, status, content):
            body = json.dumps(content, allow_nan=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            if not hmac.compare_digest(self.headers.get("Authorization", "").encode("utf-8"), authorization):
                return self.respond(403, {})
            if self.path != "/models":
                return self.respond(404, {})
            return self.respond(200, inventory)

        def do_POST(self):
            if not hmac.compare_digest(self.headers.get("Authorization", "").encode("utf-8"), authorization):
                return self.respond(403, {})
            request = urlsplit(self.path)
            if request.path in ("/v1/receipts/read", "/v1/receipts/release"):
                if receipts is None or not secret:
                    return self.respond(503, {})
                try:
                    length = int(self.headers.get("Content-Length", "0"))
                    if not 0 < length <= 512:
                        return self.respond(400, {})
                    body = self.rfile.read(length)
                    expected = signature(secret, request.path, body).hex()
                    if not hmac.compare_digest(expected, self.headers.get(SIGNATURE_HEADER, "")):
                        return self.respond(403, {})
                    args = json.loads(body)
                    task_id, dispatch_id = args['taskId'], args['dispatchId']
                    if not re.fullmatch(r'[A-Za-z0-9_-]{1,128}', task_id) or not re.fullmatch(
                            r'[A-Za-z0-9_-]{1,64}', dispatch_id):
                        return self.respond(400, {})
                except (ValueError, TypeError, KeyError):
                    return self.respond(400, {})
                try:
                    if request.path.endswith("/release"):
                        return self.respond(200, {"released": receipts.release(task_id, dispatch_id)})
                    return self.respond(200, {"receipt": receipts.lookup(task_id, dispatch_id)})
                except Exception:
                    return self.respond(503, {})
            if request.path != "/preview":
                return self.respond(404, {})
            try:
                query = parse_qs(request.query)
                model_id = int(query["modelId"][0])
                threshold = float(query["threshold"][0])
                size = int(self.headers.get("Content-Length", "0"))
                if not math.isfinite(threshold) or not 0 <= threshold <= 1 or not 0 < size <= PREVIEW_MAX_BYTES:
                    raise ValueError("Invalid preview parameters")
            except (KeyError, ValueError):
                return self.respond(400, {})
            if model_id not in detectors:
                return self.respond(404, {})
            if not slots.acquire(blocking=False):
                return self.respond(429, {})
            try:
                try:
                    data = self.rfile.read(size)
                    if len(data) != size:
                        raise ValueError("Incomplete image")
                    with Image.open(io.BytesIO(data)) as source:
                        if source.format not in {"JPEG", "MPO", "PNG", "BMP", "DIB", "WEBP", "GIF", "TIFF"} or source.width * source.height > 40_000_000:
                            raise ValueError("Unsupported image")
                        source.verify()
                    image, detections = detectors[model_id](data, threshold)
                    orig_width, orig_height = image.size
                    counts = build_statistics([{"detections": detections}], 0)
                    serialized_detections = []
                    for item in detections[:300]:
                        if not (
                            isinstance(item, dict)
                            and isinstance(item.get("label"), str)
                            and isinstance(item.get("box"), (list, tuple))
                            and len(item["box"]) == 4
                        ):
                            continue
                        raw_score = item.get("score") if item.get("score") is not None else item.get("confidence")
                        entry = {"label": str(item["label"]), "box": [float(coord) for coord in item["box"]]}
                        if isinstance(raw_score, (int, float)) and math.isfinite(float(raw_score)):
                            entry["score"] = float(raw_score)
                        serialized_detections.append(entry)
                    image.thumbnail((1800, 1800))
                    with io.BytesIO() as buffer:
                        image.save(buffer, format="JPEG", quality=90)
                        annotation = base64.b64encode(buffer.getvalue()).decode("ascii")
                    result = counts.get("singleImageResult") or {"category": "未检出目标", "confidence": None}
                except (Image.DecompressionBombError, OSError, ValueError):
                    return self.respond(400, {})
                except Exception:
                    logging.warning("Single image preview inference failed")
                    return self.respond(500, {})
                return self.respond(200, {**result, "modelId": model_id, "targetCount": len(detections),
                                          "classCounts": counts["classCounts"], "annotationBase64": annotation,
                                          "width": orig_width, "height": orig_height,
                                          "detections": serialized_detections})
            finally:
                slots.release()

    server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    threading.Thread(target=server.serve_forever, name="detection-preview", daemon=True).start()
    return server


def create_oss_bucket(settings: KafkaWorkerSettings) -> Any:
    import oss2

    auth = oss2.Auth(settings.oss_access_key_id, settings.oss_access_key_secret)
    proxy = os.getenv("DETECTION_OSS_PROXY")
    return oss2.Bucket(auth, settings.oss_endpoint, settings.oss_bucket,
                       proxies={"https": proxy, "http": proxy} if proxy else None)


def folder_source_bucket(fallback):
    """Review installations can read historical originals with their private preview connection."""
    endpoint = os.getenv("ALIYUN_OSS_PREVIEW_ENDPOINT")
    if not endpoint:
        return fallback
    import oss2
    auth = oss2.Auth(os.environ["ALIYUN_OSS_PREVIEW_ACCESSKEYID"], os.environ["ALIYUN_OSS_PREVIEW_ACCESSKEYSECRET"])
    proxy = os.getenv("FOLDER_SOURCE_PROXY")
    return oss2.Bucket(auth, endpoint, os.environ["ALIYUN_OSS_PREVIEW_BUCKETNAME"],
                       proxies={"https": proxy, "http": proxy} if proxy else None)


class LocalFolderResults:
    def __init__(self, root, prefix):
        self.root = Path(root)
        self.prefix = prefix

    def put_object(self, key, body):
        if not key.startswith(self.prefix):
            raise ValueError("Unexpected result destination")
        filename = key[len(self.prefix):]
        if not filename or filename in {".", ".."} or "/" in filename or chr(92) in filename:
            raise ValueError("Invalid result file name")
        directory = self.root / self.prefix.removeprefix("detection/folder-results/").rstrip("/")
        directory.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=directory, delete=False) as out:
            try:
                out.write(body)
                out.flush()
                os.fsync(out.fileno())
                os.replace(out.name, directory / filename)
            finally:
                Path(out.name).unlink(missing_ok=True)


def archive_result_prefix(task):
    """Only accept the server-issued detector destination for this exact execution."""
    prefix = task.result_prefix
    if prefix is None:
        if task.source_prefix.startswith("CDHC/"):
            raise ValueError("缺少实际检测人员的归档目录")
        return None  # old, already queued events retain their original receipt paths
    owner = re.fullmatch(r"CDHC/(主管/SUP|员工/DET)-([0-9]{3})/JC/(.+)/", prefix)
    if owner:
        def official(value, stage):
            if not isinstance(value,str):return False
            pattern=stage+(r"(?:-R(?!1-)[1-9][0-9]{0,5})?" if stage=="JC" else "")+r"-([0-9]{3,19})"
            match=re.fullmatch(pattern,value)
            return match is not None and int(match[1])>0
        if not official(task.detection_number, "JC") or (task.upload_number is not None and not official(task.upload_number, "SC")):
            raise ValueError("检测归档目录缺少正式编号")
        if task.upload_number and task.upload_number.rsplit("-",1)[1]!=task.detection_number.rsplit("-",1)[1]:
            raise ValueError("检测与上传必须属于同一批次")
        path = task.detection_number
        if (owner[2] == "000" or not re.fullmatch(r"det_[A-Za-z0-9_]+", task.task_id)
                or not re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}", task.dispatch_id)
                or owner[3] not in (path, path + "/runs/" + task.dispatch_id)):
            raise ValueError("检测归档目录与本轮业务编号不符")
        return prefix
    # Previously queued events retain their exact original identity and destination.
    old = re.fullmatch(r"CDHC/(主管|员工)/检测图片/([\w-]{1,50})/(det_[A-Za-z0-9_]+)/([a-f0-9-]{36})/", prefix)
    if (not old or old[3] != task.task_id or old[4] != task.dispatch_id
            or not old[2].startswith("SUP-" if old[1] == "主管" else "DET-")):
        raise ValueError("检测归档目录与执行身份不符")
    return prefix


def archive_operator(prefix):
    if not prefix.startswith("CDHC/"):
        return None
    parts = prefix.split("/")
    return {"role": parts[1], "employeeNumber": parts[2] if parts[3] == "JC" else parts[3]}


def process_folder(task, bucket, detector, expected_model_id, heartbeat, progress):
    started = datetime.now(BUSINESS_TIMEZONE).isoformat()
    total = len(task.original_keys)
    if not re.fullmatch(r"det_folder_[0-9a-f]{32}", task.task_id) or not re.fullmatch(r"[a-f0-9-]{36}", task.dispatch_id):
        raise ValueError("Invalid folder task identity")
    prefix = f"detection/folder-results/{task.task_id}/{task.dispatch_id}/"
    rows, previews, failures = [], [], []
    try:
        if expected_model_id is not None and task.model_id != expected_model_id:
            raise ValueError("所选模型没有部署到当前 Worker")
        if not total or not task.source_prefix.startswith(("detection/", "CDHC/")) or not task.source_prefix.endswith("/"):
            raise ValueError("目录清单无效")
        reader = folder_source_bucket(bucket)
        archive = archive_result_prefix(task)
        if archive:
            prefix = archive
        root = None if archive else os.getenv("FOLDER_RESULTS_DIR")
        write_prefix = None if root else os.getenv("DETECTION_OSS_WRITE_PREFIX")
        target_base = LocalFolderResults(root, prefix) if root else bucket
        uploader = OssResultUploader(target_base, write_prefix=write_prefix)
        from concurrent.futures import ThreadPoolExecutor

        tls = threading.local()

        def thread_bucket(base_bkt, slot_attr: str):
            cached = getattr(tls, slot_attr, None)
            if cached is not None:
                return cached
            if all(hasattr(base_bkt, k) for k in ("auth", "endpoint", "bucket_name")):
                import oss2
                cloned = oss2.Bucket(
                    base_bkt.auth, base_bkt.endpoint, base_bkt.bucket_name,
                    session=oss2.Session(),
                    proxies=getattr(base_bkt, "proxies", None),
                )
                setattr(tls, slot_attr, cloned)
                return cloned
            return base_bkt

        def read_source_bytes(object_key: str) -> bytes:
            last_err = None
            for attempt in range(3):
                source = None
                try:
                    bkt = thread_bucket(reader, "read_bkt")
                    source = bkt.get_object(object_key)
                    data = source.read(26214401)
                    if not data or len(data) > 26214400:
                        raise ValueError("原图大小不支持")
                    return data
                except ValueError:
                    raise
                except Exception as exc:
                    last_err = exc
                    if attempt < 2:
                        time.sleep(0.3 * (attempt + 1))
                finally:
                    if source is not None:
                        for closer in (
                            getattr(source, "close", None),
                            getattr(getattr(source, "resp", None), "close", None),
                        ):
                            if callable(closer):
                                try:
                                    closer()
                                except Exception:
                                    pass
            raise last_err

        def upload_preview_safe(dest_key: str, jpeg_bytes: bytes) -> str:
            last_err = None
            for attempt in range(3):
                try:
                    bkt = thread_bucket(target_base, "write_bkt")
                    th_uploader = OssResultUploader(bkt, write_prefix=write_prefix)
                    th_uploader._put(dest_key, jpeg_bytes)
                    return dest_key
                except ValueError:
                    raise
                except Exception as exc:
                    last_err = exc
                    if attempt < 2:
                        time.sleep(0.3 * (attempt + 1))
            raise last_err

        validated_items: List[Tuple[str, str]] = []
        for key in task.original_keys:
            name = key.removeprefix(task.source_prefix)
            if not key.startswith(task.source_prefix) or any(part in ("", ".", "..") for part in name.split("/")) or chr(92) in name or not name.lower().endswith((".jpg",".jpeg",".jfif",".png",".bmp",".webp",".gif",".tif",".tiff")):
                raise ValueError("原图不属于已派发目录")
            validated_items.append((key, name))

        # Overlap OSS download (1-slot lookahead) and preview upload (2 workers) with CPU inference
        # using isolated per-thread OSS sessions and pre-encoded JPEG bytes.
        with ThreadPoolExecutor(max_workers=1) as fetch_pool, ThreadPoolExecutor(max_workers=2) as upload_pool:
            next_fetch = fetch_pool.submit(read_source_bytes, validated_items[0][0]) if validated_items else None
            pending_uploads = []  # list of (index, key, name, detections, future)

            def drain_one():
                idx, u_key, u_name, u_dets, fut = pending_uploads.pop(0)
                try:
                    preview = fut.result()
                    previews.append(preview)
                    rows.append({"sourceKey": u_key, "fileName": u_name, "previewKey": preview, "detections": u_dets})
                except Exception as exc:
                    logging.warning("Preview upload failed for %s: %s", u_name, exc)
                    failures.append(u_name)
                done = len(rows) + len(failures)
                if progress and (done == 1 or done % 5 == 0 or done == total):
                    progress(done, len(rows), len(failures))

            for index, (key, name) in enumerate(validated_items, 1):
                cur_fetch = next_fetch
                next_fetch = (
                    fetch_pool.submit(read_source_bytes, validated_items[index][0])
                    if index < len(validated_items) else None
                )
                if heartbeat:
                    heartbeat()
                try:
                    data = cur_fetch.result()
                    image, detections = detector(data, float(task.threshold or .5))
                    buf = io.BytesIO()
                    image.save(buf, format="JPEG", quality=92, subsampling=0)
                    preview_dest = prefix + ("images/" if archive else "") + name
                    up_fut = upload_pool.submit(upload_preview_safe, preview_dest, buf.getvalue())
                    pending_uploads.append((index, key, name, detections, up_fut))
                    if len(pending_uploads) >= 3:
                        drain_one()
                except Exception as exc:
                    logging.warning("Folder inference failed for %s: %s", name, exc)
                    while pending_uploads:
                        drain_one()
                    failures.append(name)
                    done = len(rows) + len(failures)
                    if progress and (done == 1 or done % 5 == 0 or done == total):
                        progress(done, len(rows), len(failures))
            while pending_uploads:
                drain_one()
        statistics = build_statistics(rows, len(failures))
        evidence = build_defect_evidence(rows)
        statistics.update(totalImages=total, successfulImages=len(rows), failedImages=len(failures), defectCount=len(evidence))
        report_payload = {
            "schemaVersion":1,"stage":"检测图片","taskId":task.task_id,"dispatchId":task.dispatch_id,
            "uploadNumber":task.upload_number,"detectionNumber":task.detection_number,
            "sourcePrefix":task.source_prefix,"operator":archive_operator(prefix),"modelId":task.model_id,
            "threshold":task.threshold,"startedAt":started,"finishedAt":datetime.now(BUSINESS_TIMEZONE).isoformat(),
            "statistics":statistics,"results":rows,"failedImages":failures}
        report_key = prefix + ("metadata.json" if archive else "detection_results.json")
        report = None
        for attempt in range(3):
            try:
                final_uploader = OssResultUploader(thread_bucket(target_base, "final_write_bkt"), write_prefix=write_prefix)
                report = final_uploader.upload_json(report_key, report_payload)
                break
            except Exception:
                if attempt == 2:
                    raise
                time.sleep(0.4 * (attempt + 1))
        return build_finished_event(task, report, previews, statistics, evidence, len(rows), len(failures), started,
                                    "部分原图读取、推理或保存失败" if failures else None)
    except Exception:
        return build_finished_event(task, "", [], {}, [], 0, total, started, "文件夹模型检测失败，请检查模型、目录读取权限和结果存储")


def default_detector(image_bytes: bytes, threshold: float) -> Tuple[Any, List[Dict[str, Any]]]:
    if os.getenv("DETECTION_ENGINE", "deim") == "pth":
        from pth_detection_engine import run_detection_on_image_bytes
        return run_detection_on_image_bytes(image_bytes, threshold)
    if os.getenv("DETECTION_ENGINE", "deim") == "onnx":
        from onnx_detection_engine import run_detection_on_image_bytes
        return run_detection_on_image_bytes(image_bytes, threshold)
    from detection_engine import run_detection_on_image_bytes

    return run_detection_on_image_bytes(image_bytes, threshold)


def build_result_prefix(source_prefix: str) -> str:
    if source_prefix.endswith(ORIGINAL_IMAGE_SUFFIX):
        return source_prefix.removesuffix(ORIGINAL_IMAGE_SUFFIX) + "/Result/"
    if "/originals/" in source_prefix:
        return source_prefix.replace("/originals/", "/Result/")
    if "/Original/" in source_prefix:
        return source_prefix.replace("/Original/", "/Result/")
    if source_prefix.endswith("/"):
        return f"{source_prefix}Result/"
    return f"{source_prefix}/Result/"


def extract_relative_path(source_prefix: str, object_key: str) -> str:
    if object_key.startswith(source_prefix):
        return object_key[len(source_prefix):]
    return object_key.rsplit("/", 1)[-1]


def build_single_image_result(per_image_results: List[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    if len(per_image_results) != 1:
        return None
    detections = per_image_results[0].get("detections", [])
    if not detections:
        return None
    top_detection = max(
        detections,
        key=lambda item: float(item.get("confidence", item.get("score", 0.0)) or 0.0),
    )
    confidence = top_detection.get("confidence", top_detection.get("score"))
    category = str(
        top_detection.get("defectType")
        or top_detection.get("label")
        or top_detection.get("category")
        or ""
    ).strip()
    if not category or confidence is None:
        return None
    return {"category": category, "confidence": float(confidence)}


def build_statistics(per_image_results: List[Dict[str, Any]], failed_images: int) -> Dict[str, Any]:
    class_counts = {
        "Normal": 0,
        "Bent": 0,
        "Deformed": 0,
        "Rusty": 0,
        "Missing": 0,
        "Compromised": 0,
    }
    statistics = {
        "classCounts": class_counts,
        "noDetectionImages": 0,
        "missDetectionRate": 0.0,
    }
    for result in per_image_results:
        detections = result.get("detections", [])
        if not detections:
            statistics["noDetectionImages"] += 1
            continue
        for detection in detections:
            label = str(detection.get("label", "")).strip()
            normalized = label.lower()
            if normalized == "normal":
                class_counts["Normal"] += 1
            elif normalized == "bent":
                class_counts["Bent"] += 1
            elif normalized == "deformed":
                class_counts["Deformed"] += 1
            elif normalized == "rusty":
                class_counts["Rusty"] += 1
            elif normalized == "missing":
                class_counts["Missing"] += 1
            elif normalized == "compromised":
                class_counts["Compromised"] += 1

    total_images = len(per_image_results) + failed_images
    if total_images > 0:
        statistics["missDetectionRate"] = statistics["noDetectionImages"] / total_images
    single_image_result = build_single_image_result(per_image_results)
    if single_image_result is not None:
        statistics["singleImageResult"] = single_image_result
    return statistics


def build_defect_evidence(per_image_results: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    evidence: List[Dict[str, Any]] = []
    for result in per_image_results:
        image_name = str(result.get("fileName", ""))
        source_key = str(result.get("sourceKey", ""))
        preview_key = str(result.get("previewKey", ""))
        for detection in result.get("detections", []):
            label = str(detection.get("defectType") or detection.get("label") or detection.get("category") or "").strip()
            if not label or label.lower() == "normal":
                continue
            bbox = detection.get("bbox") or detection.get("box") or {}
            confidence = detection.get("confidence", detection.get("score"))
            area = detection.get("area")
            if area is None and isinstance(bbox, dict):
                width = float(bbox.get("width") or bbox.get("w") or 0)
                height = float(bbox.get("height") or bbox.get("h") or 0)
                area = width * height
            elif area is None and isinstance(bbox, (list, tuple)) and len(bbox) >= 4:
                area = abs(float(bbox[2]) - float(bbox[0])) * abs(float(bbox[3]) - float(bbox[1]))
            evidence.append(
                {
                    "imageName": image_name,
                    "sourceKey": source_key,
                    "previewKey": preview_key,
                    "defectType": label,
                    "confidence": confidence,
                    "area": area,
                    "positionRegion": str(detection.get("positionRegion") or detection.get("region") or "UNKNOWN").upper(),
                    "severityLevel": str(detection.get("severityLevel") or detection.get("severity") or "MINOR").upper(),
                    "bbox": bbox,
                }
            )
    return evidence


def build_finished_event(
    task: DetectionTaskCreatedEvent,
    result_json_key: str,
    preview_keys: List[str],
    statistics: Dict[str, Any],
    defect_evidence: List[Dict[str, Any]],
    successful_images: int,
    failed_images: int,
    started_at: str,
    error_message: Optional[str] = None,
) -> DetectionTaskFinishedEvent:
    now = datetime.now(BUSINESS_TIMEZONE).isoformat()
    status = "COMPLETED"
    if successful_images == 0 and failed_images > 0:
        status = "FAILED"
    elif failed_images > 0:
        status = "PARTIAL_FAILED"

    return DetectionTaskFinishedEvent(
        event_id=f"{task.task_id}-{task.dispatch_id}-finished",
        event_type="DETECTION_TASK_FINISHED",
        event_time=now,
        task_id=task.task_id,
        dispatch_id=task.dispatch_id,
        status=status,
        result_oss_prefix=result_json_key.rsplit("/", 1)[0] + "/",
        result_json_key=result_json_key,
        preview_keys=preview_keys,
        statistics=statistics,
        defect_evidence=defect_evidence,
        total_images=len(task.original_keys),
        successful_images=successful_images,
        failed_images=failed_images,
        error_message=error_message,
        started_at=started_at,
        finished_at=now,
    )


def serialize_finished_event(event: DetectionTaskFinishedEvent) -> str:
    return json.dumps(event.to_dict(), ensure_ascii=False)


def load_settings() -> KafkaWorkerSettings:
    return KafkaWorkerSettings.from_env()


def parse_created_event(message_value: str) -> DetectionTaskCreatedEvent:
    payload: Dict[str, Any] = json.loads(message_value)
    return DetectionTaskCreatedEvent.from_dict(payload)


def process_created_event(
    task: DetectionTaskCreatedEvent,
    bucket: Any,
    detect_image_bytes: DetectionFunction,
    expected_model_id: Optional[int] = None,
    on_progress: Optional[Callable[[], None]] = None,
) -> DetectionTaskFinishedEvent:
    uploader = OssResultUploader(bucket, write_prefix=os.getenv("DETECTION_OSS_WRITE_PREFIX"))
    threshold = float(task.threshold) if task.threshold is not None else 0.5
    started_at = datetime.now(BUSINESS_TIMEZONE).isoformat()
    if expected_model_id is not None and task.model_id != expected_model_id:
        return build_finished_event(task, "", [], {}, [], 0, len(task.original_keys), started_at,
                                    "所选模型未部署到当前检测 Worker，请选择已部署模型")
    try:
        archive = archive_result_prefix(task)
    except ValueError as error:
        return build_finished_event(task, "", [], {}, [], 0, len(task.original_keys), started_at, str(error))
    per_image_upload_items = []
    per_image_results = []
    failures: List[str] = []

    for object_key in task.original_keys:
        if on_progress:
            on_progress()
        relative_path = extract_relative_path(task.source_prefix, object_key)
        try:
            image_bytes = bucket.get_object(object_key).read()
            annotated_image, detections = detect_image_bytes(image_bytes, threshold)
            detection_payload = {
                "fileName": relative_path.rsplit("/", 1)[-1],
                "sourceKey": object_key,
                "detections": detections,
            }
            per_image_upload_items.append((relative_path, annotated_image, detection_payload))
            per_image_results.append(detection_payload)
        except Exception as exc:
            failures.append(f"{relative_path}: {exc}")
        finally:
            if on_progress:
                on_progress()

    statistics = build_statistics(per_image_results, len(failures))
    statistics["totalImages"] = len(task.original_keys)
    statistics["successfulImages"] = len(per_image_results)
    statistics["failedImages"] = len(failures)
    defect_evidence = build_defect_evidence(per_image_results)
    statistics["defectCount"] = len(defect_evidence)

    result_prefix = archive or build_result_prefix(task.source_prefix)
    error_message = "; ".join(failures[:3]) if failures else None

    try:
        _, result_json_key, preview_keys = uploader.upload_detection_results(
            result_prefix,
            per_image_upload_items,
            {
                "taskId": task.task_id, "dispatchId": task.dispatch_id,
                "uploadNumber": task.upload_number, "detectionNumber": task.detection_number,
                "stage": "检测图片", "operator": archive_operator(result_prefix), "sourcePrefix": task.source_prefix,
                "captureInfo": {
                    "captureDate": task.capture_info.capture_date,
                    "region": task.capture_info.region,
                    "collector": task.capture_info.collector,
                    "deviceName": task.capture_info.device_name,
                    "imageFolderName": task.capture_info.image_folder_name,
                },
                "statistics": statistics,
                "errors": failures,
            },
            split_layout=bool(archive) or task.source_prefix.endswith(ORIGINAL_IMAGE_SUFFIX),
        )
        for index, preview_key in enumerate(preview_keys):
            if index < len(per_image_results):
                per_image_results[index]["previewKey"] = preview_key
        defect_evidence = build_defect_evidence(per_image_results)
        statistics["defectCount"] = len(defect_evidence)
    except Exception as upload_exc:
        # OSS 上传失败：标记任务为 FAILED，确保不会卡在 PROCESSING
        error_message = (error_message + "; " if error_message else "") + f"结果上传失败: {upload_exc}"
        return build_finished_event(
            task,
            "",       # result_json_key
            [],       # preview_keys
            statistics,
            defect_evidence,
            len(per_image_results),
            len(task.original_keys),  # 全部标记为失败
            started_at,
            error_message,
        )

    return build_finished_event(
        task,
        result_json_key,
        preview_keys,
        statistics,
        defect_evidence,
        len(per_image_results),
        len(failures),
        started_at,
        error_message,
    )


def process_task_message(
    message_value: str,
    bucket: Any,
    detect_image_bytes: DetectionFunction,
) -> str:
    task = parse_created_event(message_value)
    return serialize_finished_event(process_created_event(task, bucket, detect_image_bytes))


def publish_finished_and_commit(
    producer: Any,
    consumer: Any,
    source_message: Any,
    topic: str,
    key: bytes,
    payload: bytes,
    timeout_seconds: float,
    telemetry: Optional[RuntimeTelemetry] = None,
) -> None:
    delivery = {"completed": False, "error": None}

    def on_delivery(error: Any, _message: Any) -> None:
        delivery["completed"] = True
        delivery["error"] = error

    # Correlation travels in Kafka headers, never in the durable event payload
    # or receipt hash. With telemetry disabled the original producer API stays
    # byte-for-byte compatible with callers and golden fixtures.
    headers = telemetry.inject_headers() if telemetry is not None else []
    trace_options = {"headers": headers} if headers else {}
    producer.produce(topic, key=key, value=payload, callback=on_delivery, **trace_options)
    remaining = producer.flush(timeout_seconds)
    if remaining != 0 or not delivery["completed"] or delivery["error"] is not None:
        reason = delivery["error"] if delivery["error"] is not None else remaining
        raise RuntimeError(f"finished event delivery failed: {reason}")
    consumer.commit(message=source_message, asynchronous=False)


def run_worker() -> None:
    from confluent_kafka import Consumer, Producer, TopicPartition

    settings = load_settings()
    settings.validate()
    secret = os.getenv("DETECTION_EVENT_KEY", "")
    signature(secret, 'dispatch', b'')
    progress_topic = os.getenv("KAFKA_TASK_PROGRESS_TOPIC", "detection.task.progress")
    receipts = MysqlDetectionReceipts.from_settings(settings) if settings.receipts_enabled else None
    if receipts is not None:
        receipts.validate_schema()
    from worker_health import write_health
    write_health(False)
    expected_model_id = None
    revisions = {}
    if os.getenv("DETECTION_ENGINE", "deim") in {"onnx", "pth"}:
        if os.getenv("DETECTION_ENGINE") == "pth":
            from pth_detection_engine import ensure_model_loaded
        else:
            from onnx_detection_engine import ensure_model_loaded
        expected_model_id = int(os.environ["DETECTION_MODEL_ID"])
        if expected_model_id <= 0:
            raise ValueError("DETECTION_MODEL_ID must identify the deployed model")
        revisions[expected_model_id] = ensure_model_loaded().sha256
    secondary_id = os.getenv("DETECTION_SECONDARY_MODEL_ID")
    secondary = None
    if secondary_id:
        from pth_detection_engine import PthDetectionEngine
        secondary_id = int(secondary_id)
        if os.getenv("DETECTION_ENGINE") != "pth" or secondary_id <= 0 or secondary_id == expected_model_id:
            raise ValueError("The secondary PTH model requires a distinct positive model ID")
        secondary = PthDetectionEngine(os.environ["DETECTION_SECONDARY_MODEL_MANIFEST"])
        revisions[secondary_id] = secondary.sha256
        if secondary.sha256 == revisions[expected_model_id]:
            raise ValueError("The two deployed checkpoints must be distinct")
    inference_lock = threading.Lock()

    def serialized(detector):
        def detect(content, threshold):
            with inference_lock:
                return detector(content, threshold)
        return detect

    primary_detector = serialized(default_detector)
    detectors = {expected_model_id: primary_detector}
    if secondary is not None:
        detectors[secondary_id] = serialized(secondary.detect_bytes)
    extra_manifest = os.getenv("DETECTION_EXTRA_MODELS_MANIFEST")
    if extra_manifest and os.path.isfile(extra_manifest):
        from extra_models_engine import ExtraModelRegistry
        extra_registry = ExtraModelRegistry(extra_manifest)
        for extra_id, extra_sha in extra_registry.revisions.items():
            if extra_id in detectors:
                raise ValueError(f"Extra model ID collides with primary/secondary model ID: {extra_id}")
            revisions[extra_id] = extra_sha
            detectors[extra_id] = serialized(extra_registry.make_detector(extra_id))
        logging.info("Registered %d extra detection models: %s", len(extra_registry.revisions), sorted(extra_registry.revisions.keys()))
    bucket = create_oss_bucket(settings)
    consumer = Consumer(
        {
            "bootstrap.servers": settings.kafka_bootstrap_servers,
            "group.id": settings.consumer_group,
            "auto.offset.reset": "earliest",
            "enable.auto.commit": False,
            "enable.auto.offset.store": False,
            "max.poll.interval.ms": 3600000,
        }
    )
    producer = Producer({"bootstrap.servers": settings.kafka_bootstrap_servers})

    stopped = threading.Event()
    telemetry = None
    assigned = False
    pending = {}
    next_receipt_check = 0.0

    def on_assign(client, partitions):
        nonlocal assigned
        client.assign(partitions)
        assigned = bool(partitions)
        write_health(assigned, expected_model_id)
        if telemetry is not None:
            telemetry.set_ready(assigned)

    def on_revoke(client, partitions):
        nonlocal assigned
        assigned = False
        for partition in partitions:
            pending.pop((partition.topic, partition.partition), None)
        write_health(False, expected_model_id)
        if telemetry is not None:
            telemetry.set_ready(False)

    def heartbeat():
        write_health(assigned, expected_model_id)
        if telemetry is not None:
            telemetry.set_ready(assigned)

    if threading.current_thread() is threading.main_thread():
        signal.signal(signal.SIGTERM, lambda *_: stopped.set())
        signal.signal(signal.SIGINT, lambda *_: stopped.set())
    consumer.subscribe([settings.task_created_topic], on_assign=on_assign, on_revoke=on_revoke)
    telemetry = RuntimeTelemetry.from_env("doorhandle-detection-worker", default_metrics_port=9464)
    telemetry.set_ready(assigned)

    dlq_topic = os.getenv("KAFKA_TASK_DLQ_TOPIC") or f"{settings.task_created_topic}.dlq"
    active_lease = {"task": None, "owner": None, "last_touch": 0.0}

    def publish_dlq_and_commit(source_message, reason: str):
        raw_bytes = source_message.value() or b""
        envelope = {
            "originalTopic": source_message.topic(),
            "partition": source_message.partition(),
            "offset": source_message.offset(),
            "reason": reason[:500],
            "receivedAt": datetime.now(BUSINESS_TIMEZONE).isoformat(),
            "rawPayloadBase64": base64.b64encode(raw_bytes[:65536]).decode("ascii"),
        }
        payload = json.dumps(envelope, ensure_ascii=False).encode("utf-8")
        try:
            publish_finished_and_commit(
                producer, consumer, source_message=source_message, topic=dlq_topic,
                key=source_message.key() or b"poison", payload=payload,
                timeout_seconds=settings.delivery_timeout_seconds, telemetry=telemetry)
            logging.warning(
                "Routed poison detection message to DLQ topic=%s partition=%s offset=%s reason=%s",
                dlq_topic, source_message.partition(), source_message.offset(), reason[:200],
            )
        except Exception:
            logging.exception("Failed to route poison message to DLQ; committing offset to prevent crash loop")
            consumer.commit(message=source_message, asynchronous=False)

    def heartbeat_with_lease():
        heartbeat()
        if receipts is not None and active_lease["task"] is not None and active_lease["owner"]:
            now_mono = time.monotonic()
            if now_mono - active_lease["last_touch"] >= 15.0:
                try:
                    receipts.touch(active_lease["task"], active_lease["owner"])
                    active_lease["last_touch"] = now_mono
                except Exception:
                    logging.warning("Failed to refresh worker receipt lease heartbeat")

    def handle_message(message, waiting=False):
        try:
            raw_value = message.value()
            if raw_value is None:
                raise ValueError("Empty Kafka message payload")
            verify_dispatch(secret, raw_value, message.headers())
            task = parse_created_event(raw_value.decode('utf-8'))
        except (UnicodeDecodeError, json.JSONDecodeError, KeyError, ValueError, TypeError) as parse_error:
            publish_dlq_and_commit(message, f"{type(parse_error).__name__}: {parse_error}")
            return
        attributes = {"task.id": task.task_id, "dispatch.id": task.dispatch_id,
                      "event.id": task.event_id, "model.id": task.model_id,
                      "image.count": len(task.original_keys)}
        # Kafka is an asynchronous trust boundary: link the validated source
        # trace ID, but do not merge arbitrary supplied headers into our trace.
        source_headers = message.headers() if callable(getattr(message, "headers", None)) else []
        with telemetry.span("worker.consume", attributes, headers=source_headers) as consume_span:
            def operation():
                with telemetry.span("worker.infer", attributes) as inference_span:
                    model_id = task.model_id if task.model_id in detectors else expected_model_id
                    detector = detectors[model_id]
                    if task.task_id.startswith("det_folder_"):
                        def report_progress(n, ok, failed):
                            publish_progress(producer, progress_topic, secret, task, n, ok, failed)
                        result = process_folder(task, bucket, detector, model_id, heartbeat_with_lease, report_progress)
                    else:
                        result = process_created_event(task, bucket, detector, model_id, heartbeat_with_lease)
                    # Only counts/status leave the process; business error text,
                    # image keys, capture metadata and detections remain private.
                    if hasattr(result, "successful_images"):
                        inference_span.set_attributes({"image.success_count": result.successful_images,
                                                       "image.failure_count": result.failed_images})
                        inference_span.set_outcome({"COMPLETED": "success", "PARTIAL_FAILED": "partial"}
                                                   .get(result.status, "error"))
                    return serialize_finished_event(result)
            if waiting:
                finished_payload = receipts.completed(task)
                consume_span.set_outcome("replayed")
            else:
                def on_claimed(claim):
                    active_lease["task"] = task
                    active_lease["owner"] = claim.owner
                    active_lease["last_touch"] = time.monotonic()
                try:
                    finished_payload = (
                        execute_once(task, receipts, operation, on_claimed=on_claimed)
                        if receipts is not None else operation()
                    )
                finally:
                    active_lease["task"] = None
                    active_lease["owner"] = None
            with telemetry.span("worker.publish", attributes):
                publish_finished_and_commit(
                    producer, consumer, source_message=message, topic=settings.task_finished_topic,
                    key=message.key() or task.task_id.encode('utf-8'), payload=finished_payload.encode('utf-8'),
                    timeout_seconds=settings.delivery_timeout_seconds, telemetry=telemetry)

    preview = None
    try:
        if token := os.getenv("DETECTION_PREVIEW_TOKEN"):
            preview = start_image_preview(token, detectors, revisions=revisions, receipts=receipts, secret=secret)
        while not stopped.is_set():
            message = consumer.poll(1.0)
            heartbeat()
            if pending and time.monotonic() >= next_receipt_check:
                next_receipt_check = time.monotonic() + 5.0
                for key, waiting in list(pending.items()):
                    try:
                        handle_message(waiting, waiting=True)
                    except ReceiptPending:
                        continue
                    except ReceiptReclaimable:
                        logging.warning('Reclaiming stale RUNNING receipt on paused partition %s', key)
                        try:
                            handle_message(waiting, waiting=False)
                        except ReceiptPending:
                            continue
                    pending.pop(key, None)
                    consumer.resume([TopicPartition(*key)])
            if message is None:
                continue
            if message.error():
                raise RuntimeError(str(message.error()))

            try:
                handle_message(message)
            except ReceiptPending:
                # Do not acknowledge this input or commit a later offset on its
                # partition. Other partitions remain available. Rebalance/restart
                # recovers this wait from Kafka plus the durable receipt.
                key = (message.topic(), message.partition())
                pending[key] = message
                consumer.pause([TopicPartition(*key)])
                logging.warning('Detection partition paused for receipt reconciliation')
    finally:
        try:
            write_health(False, expected_model_id)
            consumer.close()
        finally:
            if preview is not None:
                preview.shutdown()
                preview.server_close()
            telemetry.set_ready(False)
            telemetry.close()


if __name__ == "__main__":
    run_worker()
