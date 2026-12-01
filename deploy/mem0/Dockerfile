# syntax=docker/dockerfile:1
FROM python:3.12-slim@sha256:a6e34c598f2467ed0e9a8d349809fcd8b5c603269512df273a0bb1784edc11b1
LABEL io.doorhandle.memory-protocol="2"
LABEL io.doorhandle.memory-embedding-profile="siliconflow-bge-m3-v1"
LABEL io.doorhandle.model-config-format="1"
LABEL io.doorhandle.memory-gemini="1"
LABEL io.doorhandle.memory-vector-backend="qdrant"
LABEL io.doorhandle.memory-storage-generation="qdrant-bge-m3-v1"
LABEL io.doorhandle.memory-id-protocol="doorhandle-vector-sha256-v8-v1"
WORKDIR /app
ARG PIP_INDEX_URL=https://pypi.org/simple
ENV PYTHONUNBUFFERED=1 PYTHONNOUSERSITE=1 MEM0_DATA_DIR=/data \
    MEM0_TELEMETRY=false ANONYMIZED_TELEMETRY=false
COPY deploy/mem0/requirements.txt ./requirements.txt
RUN --mount=type=cache,target=/root/.cache/pip \
    pip install --disable-pip-version-check --progress-bar off --timeout 120 --retries 5 \
      --index-url "$PIP_INDEX_URL" -r requirements.txt \
    && groupadd --gid 10001 app && useradd --uid 10001 --gid app --create-home app \
    && mkdir /data && chown app:app /data
COPY --chmod=0644 memory_service/main.py memory_service/write_receipts.py memory_service/lifecycle.py memory_service/duplicate_review.py memory_service/model_config.py memory_service/embedding_config.py memory_service/qdrant_store.py python/shared/runtime_telemetry.py /app/
COPY --chmod=0644 LICENSE /app/LICENSE
USER app
EXPOSE 8081
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=10 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8081/health',timeout=4)"
CMD ["python", "-m", "uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8081", "--workers", "1"]
