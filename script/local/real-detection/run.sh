#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(git rev-parse --show-toplevel)"
: "${JAR:?}" "${JAR_SHA256:?}" "${JAR_REV:?}" "${MODELS:?}" "${LUNWEN1:?}" "${SAMPLE:?}" "${WORKER_IMAGE:?}"
git diff --quiet "$JAR_REV" HEAD -- 'doorhandle-*' pom.xml
git diff --quiet HEAD -- script/local/real-detection sql/mysql/compact/baseline sql/mysql/vision python
test "$(sha256sum "$JAR"|cut -d' ' -f1)" = "$JAR_SHA256"
test "$(docker inspect -f '{{index .Config.Labels "worker.tree"}}' "$WORKER_IMAGE")" = "$(git rev-parse HEAD:python)"
python3 - "$JAR" <<'PYTHON'
import io, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as jar:
    assert not any(name.startswith("BOOT-INF/lib/opencv-") for name in jar.namelist())
    module, = [name for name in jar.namelist() if name.startswith("BOOT-INF/lib/doorhandle-module-detection-")]
    with zipfile.ZipFile(io.BytesIO(jar.read(module))) as detection:
        classes = {name.split("/")[-1] for name in detection.namelist()}
        assert "SingleImageDetectionController.class" in classes
        retired = {"ImageDetectionController.class", "ImageInferenceServiceImpl.class",
                   "ImageDetectionAsyncService.class", "OnnxImageDetectionUtil.class"}
        assert not classes & retired, classes & retired
PYTHON
out=$(mktemp -d "$PWD/work/real-detection.XXXXXXXX")
echo "$out"
git rev-parse HEAD >"$out/revision"
echo "$JAR_SHA256 $WORKER_IMAGE" >"$out/artifacts"
dir=$PWD/script/local/real-detection
ids=()
run(){
 local cid
 cid=$(docker run -d "$@")
 ids+=("$cid")
 last=$cid
}
cleanup(){
 chmod 600 "$out/gpu.jsonl" 2>/dev/null || true
 set +e
 for ((i=${#ids[@]}-1;i>=0;i--)); do
   docker logs "${ids[i]}" >"$out/service-$i.log" 2>&1
   docker rm -fv "${ids[i]}" >/dev/null
 done
}
trap cleanup EXIT
run --network none --hostname localhost redis:7.4.12-alpine3.22 redis-server --save ""
net=("--network=container:$last")
export MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)
run "${net[@]}" --tmpfs /var/lib/mysql:rw,size=1g -e MYSQL_ROOT_PASSWORD m.daocloud.io/docker.io/library/mysql:8.4 --skip-log-bin --innodb-flush-log-at-trx-commit=2
db=$last
run "${net[@]}" -e KAFKA_NODE_ID=1 -e KAFKA_PROCESS_ROLES=broker,controller -e KAFKA_LISTENERS=PLAINTEXT://127.0.0.1:9092,CONTROLLER://127.0.0.1:9093 -e KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://127.0.0.1:9092 -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 -e KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1 -e KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1 m.daocloud.io/docker.io/apache/kafka:4.2.2
broker=$last
sql(){ docker exec -i "$db" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -NB --default-character-set=utf8mb4 "$@"' sh "$@"; }
for i in {1..75}; do
 if [ "$(sql -e 'select @@skip_networking' 2>/dev/null || true)" = 0 ]; then break; fi
 sleep 1
done
export DB_PASSWORD=$(openssl rand -hex 24) DETECTION_RECEIPT_DB_PASSWORD=$(openssl rand -hex 24) LOGIN=$(openssl rand -hex 18)
hash=$(python -c 'import bcrypt,os; print(bcrypt.hashpw(os.environ["LOGIN"].encode(),bcrypt.gensalt(10,prefix=b"2a")).decode())')
sql <<SQL
CREATE DATABASE acceptance CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE vision_test;
CREATE USER 'backend'@'%' IDENTIFIED BY '$DB_PASSWORD';
CREATE USER 'vision'@'%' IDENTIFIED BY '$DETECTION_RECEIPT_DB_PASSWORD';
GRANT ALL ON acceptance.* TO 'backend'@'%';
SQL
sql vision_test <sql/mysql/vision/receipt.sql
sql -e "GRANT SELECT,INSERT,UPDATE ON vision_test.detection_receipt TO 'vision'@'%'"
for f in sql/mysql/compact/baseline/*.sql; do
 if grep -q 'CREATE TRIGGER ' "$f"; then
   { echo 'DELIMITER $$'; cat "$f"; printf '\nDELIMITER ;\n'; } |sql acceptance
 else sql acceptance <"$f"; fi
done
sql acceptance <<SQL
ALTER TABLE detection_task ADD COLUMN upload_number VARCHAR(32) COLLATE utf8mb4_bin, ADD COLUMN detection_number VARCHAR(32) COLLATE utf8mb4_bin, ADD COLUMN verification_number VARCHAR(32) COLLATE utf8mb4_bin, ADD COLUMN registered_folder_name VARCHAR(128) COLLATE utf8mb4_unicode_ci;
INSERT INTO organization_department(id,name) VALUES(20,'验收组');
INSERT INTO model_management(model_id,model_name,version,model_path,status,is_default,published_at)
VALUES(106,'Fourband','v5-fourband-v1','inference://models/106','PUBLISHED',1,NOW()),(107,'WACGA Shrinkage','v5-wacga-s3','inference://models/107','PUBLISHED',0,NOW());
INSERT INTO employee(id,employee_number,name,contact,department,employee_type,gender,hire_date,status,department_id) VALUES(1,'DET-001','Inspector','fixture','验收组','DETECTION','UNKNOWN','2020-01-01','ACTIVE',20);
INSERT INTO users(id,username,password,role,employee_id,binding_version,binding_history_present) VALUES(1,'inspector.demo','$hash','INSPECTOR',1,1,TRUE);
SQL
for topic in created finished progress; do
 docker exec "$broker" /opt/kafka/bin/kafka-topics.sh --bootstrap-server 127.0.0.1:9092 --create --topic "detection.task.$topic" --replication-factor 1 --partitions 1
done
mounts=()
for part in classic_cnn_outputs_pt230_cu121 yolo_cdhc_outputs_full_bs4_132e_noes_pt230_cu121 DEIMv2; do
 test -d "$LUNWEN1/$part"
 mounts+=(-v "$(realpath "$LUNWEN1/$part"):/lunwen1/$part:ro")
done
export DETECTION_EVENT_KEY=$(openssl rand -hex 32) DETECTION_PREVIEW_TOKEN=$(openssl rand -hex 24) JWT_SECRET=$(openssl rand -hex 48) ALIYUN_OSS_ACCESS_KEY_SECRET=$(openssl rand -hex 24)
shared=(-e DETECTION_PREVIEW_TOKEN -e DETECTION_EVENT_KEY -e ALIYUN_OSS_ENDPOINT=http://127.0.0.1:9876 -e ALIYUN_OSS_BUCKET=local-fixture -e ALIYUN_OSS_ACCESS_KEY_ID=fixture -e ALIYUN_OSS_ACCESS_KEY_SECRET)
touch "$out/gpu.jsonl"
chmod 622 "$out/gpu.jsonl"
run "${net[@]}" "${shared[@]}" -v "$(realpath "$MODELS"):/models:ro" -e DETECTION_ENGINE=pth --gpus device=0 "${mounts[@]}" -v "$dir/gpu.py:/gpu.py:ro" -v "$out/gpu.jsonl:/evidence/gpu.jsonl" -e DETECTION_EXTRA_MODELS_MANIFEST=/models/extra_models_manifest.json -e DETECTION_DEVICE=cuda -e DETECTION_MODEL_ID=106 -e DETECTION_SOURCE_DIR=/opt/model-source -e DETECTION_MODEL_MANIFEST=/models/manifest.json -e DETECTION_SECONDARY_MODEL_ID=107 -e DETECTION_SECONDARY_MODEL_MANIFEST=/models/comparison/manifest.json -e KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:9092 -e DETECTION_WORKER_RECEIPTS_ENABLED=true -e DETECTION_RECEIPT_DB_HOST=127.0.0.1 -e DETECTION_RECEIPT_DB_PORT=3306 -e DETECTION_RECEIPT_DB_DATABASE=vision_test -e DETECTION_RECEIPT_DB_USER=vision -e DETECTION_RECEIPT_DB_PASSWORD --entrypoint python "$WORKER_IMAGE" /gpu.py
run "${net[@]}" "${shared[@]}" -e DETECTION_PREVIEW_URL=http://127.0.0.1:9087 -e DB_USERNAME=backend -e DB_PASSWORD -e JWT_SECRET -e "DB_URL=jdbc:mysql://127.0.0.1:3306/acceptance?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai" -e DASHSCOPE_API_KEY=fixture-only -e DASHSCOPE_BASE_URL=http://127.0.0.1:1/v1 -e AGENTSCOPE_AI_WORKSPACE=/tmp/agent-test -e AGENTSCOPE_AI_ENABLED=true -e DETECTION_EVENT_KEY  --user "$(id -u):$(id -g)" -e HOME=/tmp -e SERVER_ADDRESS=127.0.0.1 -e SERVER_PORT=8080 -e APP_CORS_ALLOWED_ORIGINS=http://127.0.0.1:8080 -e OPERATIONS_AUDIT_ENABLED=true -e APP_REDIS_ENABLED=true -e REDIS_HOST=127.0.0.1 -e REDIS_PORT=6379 -e APP_KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:9092 -e APP_KAFKA_ENABLED=true -e APP_REPORT_EVENTS_ENABLED=false -e APP_SEMANTIC_ENABLED=false -e MEM0_ENABLED=false -e DETECTION_UPLOAD_DIR=/tmp/work/images -e UPLOAD_ROOT_DIR=/tmp/work -e AGENT_WORKSPACE_ROOT=/tmp/work/agents -e DETECTION_EXECUTION_COMMANDS_ENABLED=true -e APP_DETECTION_WORKER_ENABLED=true -v "$(realpath "$JAR"):/app/app.jar:ro" -w /tmp --entrypoint java maven:3.9.9-eclipse-temurin-17 -Duser.home=/tmp -Xmx1500m -jar /app/app.jar
run "${net[@]}" "${mounts[@]}" --user "$(id -u):$(id -g)" -e LOGIN -e DETECTION_PREVIEW_TOKEN -e DB_PASSWORD -e DETECTION_RECEIPT_DB_PASSWORD -v "$out:/evidence" -v "$dir/check.py:/check.py:ro" -v "$(realpath "$SAMPLE"):/sample.jpg:ro" -v "$(realpath "$MODELS"):/models:ro" -w /evidence --entrypoint python "$WORKER_IMAGE" -u /check.py
docker logs -f "$last"
test "$(docker wait "$last")" = 0
test -s "$out/verified.json"
