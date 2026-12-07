import base64
import io
import json
from contextlib import closing
from http.client import HTTPConnection

import pytest

from kafka_detection_worker import (
    build_defect_evidence,
    build_statistics,
    publish_finished_and_commit,
    process_created_event,
    start_image_preview,
)
from kafka_event_models import DetectionTaskCreatedEvent


class FakeProducer:
    def __init__(self, delivery_error=None, remaining=0, invoke_callback=True):
        self.delivery_error = delivery_error
        self.remaining = remaining
        self.invoke_callback = invoke_callback

    def produce(self, topic, key, value, callback):
        if self.invoke_callback:
            callback(self.delivery_error, object())

    def flush(self, timeout):
        return self.remaining


class FakeConsumer:
    def __init__(self):
        self.committed = []

    def commit(self, message, asynchronous):
        assert asynchronous is False
        self.committed.append(message)


def test_single_image_statistics_expose_remote_category_and_confidence():
    statistics = build_statistics(
        [{
            "fileName": "door.jpg",
            "detections": [
                {"label": "Bent", "score": 0.73, "box": [10, 20, 60, 80]},
                {"label": "Rusty", "score": 0.91, "box": [15, 25, 70, 95]},
            ],
        }],
        failed_images=0,
    )

    assert statistics["singleImageResult"] == {
        "category": "Rusty",
        "confidence": 0.91,
    }


def test_single_image_preview_uses_the_selected_live_detector():
    from PIL import Image

    with io.BytesIO() as buffer:
        Image.new("RGB", (12, 8)).save(buffer, format="JPEG")
        image_bytes = buffer.getvalue()
    with io.BytesIO() as buffer:
        Image.new("RGB", (12, 8)).save(buffer, format="BMP")
        bmp_bytes = buffer.getvalue()
    calls = []

    def detector(model, detections):
        def detect(content, threshold):
            calls.append((model, threshold))
            assert content in (image_bytes, bmp_bytes)
            return Image.new("RGB", (12, 8)), detections
        return detect

    server = start_image_preview("private-preview", {
        106: detector(106, [{"label": "Bent", "confidence": 0.73, "box": [1.0, 2.0, 10.0, 7.0]}]),
        107: detector(107, []),
    }, port=0, revisions={106: "a" * 64, 107: "b" * 64})

    def request(model, data=image_bytes, threshold="0.5", token="private-preview"):
        with closing(HTTPConnection("127.0.0.1", server.server_port, timeout=3)) as connection:
            connection.request("POST", f"/preview?modelId={model}&threshold={threshold}", data,
                               {"Authorization": f"Bearer {token}"})
            response = connection.getresponse()
            return response.status, json.loads(response.read())

    try:
        for token, status in [("incorrect", 403), ("private-preview", 200)]:
            with closing(HTTPConnection("127.0.0.1", server.server_port, timeout=3)) as connection:
                connection.request("GET", "/models", headers={"Authorization": "Bearer " + token})
                inventory = connection.getresponse()
                assert inventory.status == status
                if status == 200:
                    assert json.loads(inventory.read()) == [{"modelId": 106, "revision": "a" * 16},
                                                            {"modelId": 107, "revision": "b" * 16}]
        assert request(106, token="incorrect")[0] == 403
        assert request(110)[0] == 404
        assert request(106, threshold="nan")[0] == 400
        assert request(106, data=b"")[0] == 400
        assert request(106, data=b"invalid image")[0] == 400
        status, first = request(106)
        assert status == 200
        assert (first["modelId"], first["category"], first["confidence"]) == (106, "Bent", 0.73)
        assert first["targetCount"] == first["classCounts"]["Bent"] == 1
        assert (first["width"], first["height"]) == (12, 8)
        assert first["detections"] == [{"label": "Bent", "box": [1.0, 2.0, 10.0, 7.0], "score": 0.73}]
        with Image.open(io.BytesIO(base64.b64decode(first["annotationBase64"]))) as annotation:
            assert annotation.format == "JPEG" and annotation.size == (12, 8)
        status, second = request(107, threshold="1")
        assert status == 200
        assert (second["modelId"], second["targetCount"], second["confidence"]) == (107, 0, None)
        assert (second["width"], second["height"], second["detections"]) == (12, 8, [])
        assert request(106, data=bmp_bytes)[0] == 200
        assert calls == [(106, 0.5), (107, 1.0), (106, 0.5)]
    finally:
        server.shutdown()
        server.server_close()


def test_defect_evidence_accepts_worker_score_and_list_box():
    evidence = build_defect_evidence(
        [{
            "fileName": "door.jpg",
            "sourceKey": "source/door.jpg",
            "previewKey": "result/door.jpg",
            "detections": [
                {"label": "Bent", "score": 0.73, "box": [10, 20, 60, 80]},
            ],
        }]
    )

    assert evidence[0]["confidence"] == 0.73
    assert evidence[0]["area"] == 3000.0


def test_publish_success_commits_source_message():
    producer = FakeProducer()
    consumer = FakeConsumer()

    publish_finished_and_commit(
        producer, consumer, source_message="source", topic="finished",
        key=b"task-1", payload=b"{}", timeout_seconds=2.0,
    )

    assert consumer.committed == ["source"]


def test_delivery_failure_does_not_commit():
    producer = FakeProducer(delivery_error=RuntimeError("broker down"))
    consumer = FakeConsumer()

    with pytest.raises(RuntimeError, match="finished event delivery failed"):
        publish_finished_and_commit(
            producer, consumer, source_message="source", topic="finished",
            key=b"task-1", payload=b"{}", timeout_seconds=2.0,
        )

    assert consumer.committed == []


def test_flush_timeout_does_not_commit():
    producer = FakeProducer(remaining=1, invoke_callback=False)
    consumer = FakeConsumer()

    with pytest.raises(RuntimeError, match="finished event delivery failed"):
        publish_finished_and_commit(
            producer, consumer, source_message="source", topic="finished",
            key=b"task-1", payload=b"{}", timeout_seconds=2.0,
        )

    assert consumer.committed == []


def test_trace_context_uses_headers_without_changing_payload_or_commit_order():
    calls = []
    source = object()
    original = b'{"taskId":"task-1","dispatchId":"dispatch-1","status":"COMPLETED"}'
    header = ("traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")
    class Telemetry:
        def inject_headers(self):
            return [header]
    class Producer:
        def produce(self, topic, key, value, callback, headers):
            assert value is original
            assert headers == [header]
            calls.append("produce")
            callback(None, object())
        def flush(self, timeout):
            calls.append("acknowledged")
            return 0
    class Consumer:
        def commit(self, message, asynchronous):
            assert message is source and asynchronous is False
            calls.append("commit")
    publish_finished_and_commit(Producer(), Consumer(), source, "finished", b"task-1", original, 2,
                                telemetry=Telemetry())
    assert calls == ["produce", "acknowledged", "commit"]


def test_trace_headers_do_not_change_unacknowledged_result_semantics():
    class Telemetry:
        def inject_headers(self):
            return [("traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")]
    class Producer:
        def produce(self, *args, **kwargs):
            kwargs["callback"](RuntimeError("delivery unknown"), object())
        def flush(self, timeout):
            return 0
    consumer = FakeConsumer()
    with pytest.raises(RuntimeError, match="delivery failed"):
        publish_finished_and_commit(Producer(), consumer, "source", "finished", b"task-1", b"{}", 2,
                                    telemetry=Telemetry())
    assert consumer.committed == []


def test_undeployed_model_fails_without_reading_or_mislabeling_images():
    task=DetectionTaskCreatedEvent(event_id='e',event_type='DETECTION_TASK_CREATED',event_time='',
        task_id='task',dispatch_id='dispatch',bucket_name='private',source_prefix='originals/',
        original_keys=['originals/door.jpg'],model_id=99)
    def forbidden_detector(*args):
        pytest.fail('Must not run a different model under the requested model ID')
    finished=process_created_event(task,object(),forbidden_detector,expected_model_id=12)
    assert finished.status=='FAILED'
    assert finished.successful_images==0 and finished.failed_images==1
    assert finished.preview_keys==[] and finished.result_json_key==''
    # Even a worker running on a UTC host publishes explicit Beijing offsets.
    assert finished.started_at.endswith('+08:00')
    assert finished.finished_at.endswith('+08:00')


def test_folder_detection_keeps_originals_and_reports_real_progress(tmp_path, monkeypatch):
    import io
    import json
    from kafka_detection_worker import process_folder
    from PIL import Image

    class Source:
        def get_object(self, key):
            if key.endswith('bad.jpg'):
                raise OSError('unavailable')
            return io.BytesIO(b'original')

    monkeypatch.delenv('ALIYUN_OSS_PREVIEW_ENDPOINT', raising=False)
    monkeypatch.setenv('FOLDER_RESULTS_DIR', str(tmp_path))
    prefix = 'detection/example/Original/'
    task = DetectionTaskCreatedEvent.from_dict({
        'taskId':'det_folder_'+'1'*32,'dispatchId':'00000000-0000-4000-8000-000000000001',
        'sourcePrefix':prefix,'originalKeys':[prefix+'good.jpg',prefix+'bad.jpg'],'modelId':106
    })
    seen = []
    result = process_folder(task, Source(), lambda data,t: (Image.new('RGB',(4,4)),[{'label':'Bent'}]),
                            106,None,lambda *args:seen.append(args))
    assert seen == [(1,1,0),(2,1,1)]
    assert result.status == 'PARTIAL_FAILED'
    assert result.statistics['classCounts']['Bent'] == 1
    assert len(result.statistics['classCounts']) == 6
    location = tmp_path / task.task_id / task.dispatch_id
    assert json.loads((location/'detection_results.json').read_text())['failedImages']==['bad.jpg']
    assert (location/'good.jpg').is_file()
    assert not (location/'bad.jpg').exists()


def test_review_writes_only_under_new_upload_root():
    import pytest
    from unittest.mock import Mock
    from oss_result_uploader import OssResultUploader
    root = "detection/图片上传/"
    bucket = Mock()
    out = OssResultUploader(bucket, write_prefix=root)
    out.upload_json(root+"员工上传/DET-0001/批次/Result/detection_results.json", {})
    for key in ("detection/历史/Result/a.json", root+"../历史/a.json"):
        with pytest.raises(ValueError):
            out.upload_json(key,{})
    assert bucket.put_object.call_count == 1


def test_cdhc_archive_uses_actual_detector_even_with_local_results_configured(monkeypatch, tmp_path):
    from PIL import Image
    from kafka_detection_worker import process_folder
    monkeypatch.delenv("ALIYUN_OSS_PREVIEW_ENDPOINT", raising=False)
    monkeypatch.setenv("FOLDER_RESULTS_DIR", str(tmp_path))
    monkeypatch.setenv("DETECTION_OSS_WRITE_PREFIX", "CDHC/")
    task_id = "det_folder_" + "a" * 32
    dispatch_id = "12345678-1234-1234-1234-123456789abc"
    source = "CDHC/主管/SUP-001/SC/SC-161/images/"
    destination = "CDHC/员工/DET-001/JC/JC-161/"
    task = DetectionTaskCreatedEvent("e", "DETECTION_TASK_CREATED", "", task_id, dispatch_id, "bucket", source,
                                     original_keys=[source+"nested/01.jpg"], model_id=106, result_prefix=destination,
                                     upload_number="SC-161", detection_number="JC-161")
    class Bucket:
        def __init__(self): self.objects = {}
        def get_object(self, key):
            assert key == source+"nested/01.jpg"
            return io.BytesIO(b"original")
        def put_object(self, key, value): self.objects[key] = value
    bucket = Bucket()
    result = process_folder(task, bucket, lambda data,t: (Image.new("RGB",(4,4)),[]),106,None,None)
    assert result.status == "COMPLETED"
    assert result.result_json_key == destination+"metadata.json"
    assert result.preview_keys == [destination+"images/nested/01.jpg"]
    metadata = json.loads(bucket.objects[result.result_json_key])
    assert metadata["operator"] == {"role":"员工","employeeNumber":"DET-001"}
    assert metadata["uploadNumber"] == "SC-161" and metadata["detectionNumber"] == "JC-161"
    assert metadata["sourcePrefix"] == source
    assert not list(tmp_path.iterdir())
    bucket.objects.clear()
    task.result_prefix = destination.replace("JC-161","JC-311")
    denied = process_folder(task,bucket,lambda *args: pytest.fail("must not infer"),106,None,None)
    assert denied.status == "FAILED"
    assert not bucket.objects
    task.result_prefix = destination.replace("DET-001", "EMP-001")
    assert process_folder(task,bucket,lambda *args: pytest.fail("must not infer"),106,None,None).status == "FAILED"
    task.result_prefix = None
    assert process_folder(task,bucket,lambda *args: pytest.fail("must not infer"),106,None,None).status == "FAILED"


def test_agent_batch_archive_exposes_stage_numbers_alongside_the_original_summary():
    from oss_result_uploader import OssResultUploader
    class Bucket:
        def put_object(self, key, data):
            self.key, self.document = key, json.loads(data)
    bucket = Bucket()
    summary = {"taskId": "det_batch_1", "uploadNumber": "SC-161", "detectionNumber": "JC-161",
               "stage": "检测图片", "operator": {"employeeNumber": "DET-001"}}
    prefix = "CDHC/员工/DET-001/JC/JC-161/"
    OssResultUploader(bucket).upload_detection_results(prefix, [], summary, split_layout=True)
    assert bucket.key == prefix + "metadata.json"
    assert bucket.document == {**summary, "summary": summary, "results": []}
