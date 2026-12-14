"""Runs only inside the disposable, network-disabled acceptance stack."""
import base64
import hashlib
import io
import json
import os
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import unquote, urlsplit
from xml.sax.saxutils import escape

import pymysql
import requests
from PIL import Image

objects = {}
base = "http://127.0.0.1:8080"
storage = "http://127.0.0.1:9876"
sample = Path("/sample.jpg").read_bytes()
session = requests.Session()
session.trust_env = False


class Storage(BaseHTTPRequestHandler):
    """Local object bytes only. No model or task endpoints."""
    def log_message(self, *args):
        pass

    def key(self):
        return unquote(urlsplit(self.path).path).lstrip("/").removeprefix("local-fixture/")

    def respond(self, data):
        if data is None:
            return self.send_error(404)
        self.send_response(200)
        self.send_header("ETag", hashlib.md5(data).hexdigest())
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Last-Modified", self.date_time_string())
        self.send_header("Content-Type", "image/jpeg" if self.key().endswith(".jpg") else "application/octet-stream")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def do_PUT(self):
        objects[self.key()] = self.rfile.read(int(self.headers["Content-Length"]))
        self.respond(b"")

    def do_GET(self):
        if not self.key():
            items = "".join(f"<Contents><Key>{escape(k)}</Key><Size>{len(v)}</Size></Contents>" for k,v in objects.items())
            return self.respond(f"<ListBucketResult><IsTruncated>false</IsTruncated>{items}</ListBucketResult>".encode())
        self.respond(objects.get(self.key()))

    do_HEAD = do_GET


def ready(url, **kwargs):
    for _ in range(120):
        try:
            response = session.get(url, timeout=2, **kwargs)
            if response.ok:
                return response.json()
        except requests.ConnectionError:
            pass
        time.sleep(1)
    raise RuntimeError(url)


def api(path, body=None, **kwargs):
    headers = kwargs.pop("headers", {})
    if "XSRF-TOKEN" in session.cookies:
        headers["X-XSRF-TOKEN"] = unquote(session.cookies["XSRF-TOKEN"])
    headers["X-Request-ID"] = (body or {}).get("requestId", str(uuid.uuid4()))
    method = "POST" if body is not None or "data" in kwargs else "GET"
    r = session.request(method, base + "/api/" + path, json=body, headers=headers, timeout=90, **kwargs)
    if not r.ok or r.json()["code"] != 200:
        raise RuntimeError((path, r.status_code, r.text[:350]))
    return r.json().get("data")


def query(db, statement, args=()):
    user, key = ("backend", "DB_PASSWORD") if db == "acceptance" else ("vision", "DETECTION_RECEIPT_DB_PASSWORD")
    with pymysql.connect(host="127.0.0.1", database=db, user=user, password=os.environ[key]) as conn, conn.cursor() as c:
        c.execute(statement, args)
        return c.fetchall()


def annotation(name, data):
    Image.open(io.BytesIO(data)).verify()
    assert data != sample
    Path(name).write_bytes(data)


def batch(mid):
    label = f"CDHC-{mid}"
    file = dict(fileName="sample.jpg", contentType="image/jpeg", relativePath=label+"/sample.jpg", fileSize=len(sample))
    path = "detection/tasks"
    created = api(path, dict(taskType="BATCH", modelId=mid, threshold=0.5, requestId=str(uuid.uuid4()),
        captureInfo=dict(captureDate="unknown-date", region="未知", collector="unknown-collector",
                         deviceName="unknown-device", imageFolderName=label),
        metadata=dict(rootDirectory=label, images=[dict(path="sample.jpg", attributes={"SHA256": digest})]), files=[file]))
    task = created["taskId"]
    path += "/" + task
    upload, = created["uploadUrls"]
    signed = urlsplit(upload["putUrl"])
    assert signed.hostname == "127.0.0.1" and signed.port == 9876
    session.put(upload["putUrl"], data=sample, headers={"Content-Type":"image/jpeg"}, timeout=10, allow_redirects=False).raise_for_status()
    assert objects[upload["objectKey"]] == sample
    version = str(api(path)["version"])
    api(path + "/mark-uploaded", dict(requestId=str(uuid.uuid4()), uploadedFiles=[
        dict(fileName="sample.jpg", objectKey=upload["objectKey"])]),
        headers={"If-Match":'"'+version+'"', "X-Expected-Version":version})
    previous = None
    for _ in range(120):
        state = api(path)
        if state["status"] != previous:
            previous = state["status"]
            print(task, previous, state.get("errorMessage"))
        if previous in ("COMPLETED", "FAILED", "PARTIAL_FAILED", "CANCELLED"):
            break
        time.sleep(1)
    assert previous == "COMPLETED" and state["successfulImages"] == 1 and state["failedImages"] == 0
    assert api(path + "/result")
    row, = query("acceptance", "SELECT model_id,status,successful_images,failed_images,dispatch_id,last_finished_event_id,result_json_oss_key FROM detection_task WHERE task_id=%s", (task,))
    assert row[:4] == (mid, "COMPLETED", 1, 0) and all(row[4:])
    receipt, = query("vision_test", "SELECT status,result_json,result_sha256 FROM detection_receipt WHERE resource_id=%s AND run_id=%s", (task,row[4]))
    status, raw, sha = receipt
    assert status == "COMPLETED" and hashlib.sha256(raw.encode()).hexdigest() == sha
    event = json.loads(raw)
    assert event["taskId"] == task and event["eventId"] == row[5] and event["status"] == status
    report = json.loads(objects[row[6]])
    Path(f"report-{mid}.json").write_bytes(objects[row[6]])
    assert report["summary"]["taskId"] == task
    item, = report["results"]
    assert item["detections"]
    annotation(f"batch-{mid}.jpg", objects[item["previewKey"]])
    return dict(taskId=task, modelId=mid, status=status, successfulImages=1, failedImages=0,
                dispatchId=row[4], eventId=row[5], receiptSha256=sha, detections=item["detections"])


assert __debug__
server = ThreadingHTTPServer(("127.0.0.1",9876), Storage)
threading.Thread(target=server.serve_forever,daemon=True).start()
digest = hashlib.sha256(sample).hexdigest()
models = {}
for mid, folder in [(106,Path("/models")), (107,Path("/models/comparison"))]:
    manifest = json.loads((folder/"manifest.json").read_text())
    models[mid] = hashlib.sha256((folder/manifest["modelFile"]).read_bytes()).hexdigest()
    assert models[mid] == manifest["checkpointSha256"]
inventory = ready("http://127.0.0.1:9087/models", headers={"Authorization":"Bearer "+os.environ["DETECTION_PREVIEW_TOKEN"]})
print(inventory)
assert {m["modelId"]:m["revision"] for m in inventory} == {k:v[:16] for k,v in models.items()}
assert ready(base+"/actuator/health")["status"] == "UP"
session.headers["Origin"] = base
auth = api("auth/login", dict(username="inspector.demo", password=os.environ["LOGIN"]))
session.headers["X-Account-Context"] = auth["accountContext"]
assert {m["modelId"] for m in api("models/single-test-models")} == set(models)
previews = []
for mid in models:
    data = api(f"image-detection/preview?modelId={mid}&threshold=0.5", data=sample, headers={"Content-Type":"image/jpeg"})
    annotation(f"preview-{mid}.jpg",base64.b64decode(data.pop("annotationBase64")))
    print(mid,data)
    assert data["modelId"] == mid and data["targetCount"] > 0
    previews.append(data)
assert query("acceptance","SELECT COUNT(*) FROM detection_task") == ((0,),)
batches = [batch(mid) for mid in models]
assert query("vision_test","SELECT COUNT(*) FROM detection_receipt") == ((2,),)
assert query("acceptance","SELECT COUNT(*) FROM detection_task") == ((2,),)
Path("verified.json").write_text(json.dumps(dict(sampleSha256=digest, models=models, previews=previews, batches=batches),
                                          ensure_ascii=False, indent=2))
print("Verified",len(batches),"tasks")
