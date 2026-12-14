"""Observe actual CUDA convolution outputs without changing inference results."""
import json
import sys
import threading

import torch

sys.path.insert(0, "/app")
import kafka_detection_worker
from extra_models_engine import ClassicCnnEngine, YoloEngine, DeimExtraEngine
from pth_detection_engine import PthDetectionEngine

if not torch.cuda.is_available():
    raise RuntimeError("CUDA required for detection acceptance")
local = threading.local()


def observe(layer, args, result):
    if isinstance(layer, torch.nn.Conv2d) and hasattr(local, "devices"):
        local.devices.add((str(layer.weight.device), str(result.device)))


def measure(detect):
    def checked(engine, *args, **kwargs):
        print("CUDA inference", type(engine).__name__, flush=True)
        local.devices = set()
        result = detect(engine, *args, **kwargs)
        if local.devices != {("cuda:0", "cuda:0")}:
            raise RuntimeError(f"Missing CUDA inference evidence: {local.devices}")
        torch.cuda.synchronize()
        with open("/evidence/gpu.jsonl", "a") as log:
            print(json.dumps(dict(engine=type(engine).__name__, gpu=torch.cuda.get_device_name(),
                                  devices=sorted(local.devices))), file=log)
        return result
    return checked


torch.nn.modules.module.register_module_forward_hook(observe)
for cls in (PthDetectionEngine, ClassicCnnEngine, YoloEngine, DeimExtraEngine):
    cls.detect_bytes = measure(cls.detect_bytes)
kafka_detection_worker.run_worker()
