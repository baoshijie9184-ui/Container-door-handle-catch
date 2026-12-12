"""Multi-family lazy-loaded inference engine for extra CDHC detection models.

Supports:
  - classic_cnn: Torchvision Faster R-CNN R50-C4, SSD300-VGG16, Faster R-CNN R50-FPN
  - yolo: Ultralytics YOLOv5su / YOLOv8s / YOLO11s / YOLO26s (.pt)
  - deim: DEIMv2 / D-FINE / DEIM / RT-DETRv2 (.pth + YAMLConfig)

Uses an LRU cache so many models can be registered in /inventory without
exceeding container memory limits at startup.
"""
from collections import OrderedDict
import gc
import hashlib
import io
import json
import logging
import math
import os
from pathlib import Path
import sys
import time

import numpy as np
from PIL import Image, ImageOps
from detection_image import NAMES, annotate


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _prepare_image(image: Image.Image, threshold: float) -> Image.Image:
    if not math.isfinite(threshold) or not 0.0 <= threshold <= 1.0:
        raise ValueError("Detection threshold must be between zero and one")
    image = ImageOps.exif_transpose(image).convert("RGB")
    if image.width * image.height > 40_000_000:
        raise ValueError("Image exceeds inference pixel limit")
    return image


def _build_faster_rcnn_r50_c4(num_classes: int = 7):
    import torch.nn as nn
    from torchvision.models import resnet50
    from torchvision.models.detection import FasterRCNN
    from torchvision.models.detection.anchor_utils import AnchorGenerator
    from torchvision.models.detection.faster_rcnn import FastRCNNPredictor
    from torchvision.ops import MultiScaleRoIAlign

    class Res5BoxHead(nn.Module):
        def __init__(self, layer4: nn.Module):
            super().__init__()
            self.layer4 = layer4
            self.avgpool = nn.AdaptiveAvgPool2d(1)

        def forward(self, x):
            x = self.layer4(x)
            x = self.avgpool(x)
            return x.flatten(start_dim=1)

    resnet = resnet50(weights=None)
    backbone = nn.Sequential(
        resnet.conv1,
        resnet.bn1,
        resnet.relu,
        resnet.maxpool,
        resnet.layer1,
        resnet.layer2,
        resnet.layer3,
    )
    backbone.out_channels = 1024
    rpn_anchor_generator = AnchorGenerator(
        sizes=((32, 64, 128, 256, 512),),
        aspect_ratios=((0.5, 1.0, 2.0),),
    )
    roi_pooler = MultiScaleRoIAlign(featmap_names=["0"], output_size=14, sampling_ratio=2)
    box_head = Res5BoxHead(resnet.layer4)
    box_predictor = FastRCNNPredictor(2048, num_classes)
    return FasterRCNN(
        backbone=backbone,
        num_classes=None,
        rpn_anchor_generator=rpn_anchor_generator,
        box_roi_pool=roi_pooler,
        box_head=box_head,
        box_predictor=box_predictor,
    )


class ClassicCnnEngine:
    def __init__(self, spec: dict):
        import torch
        from torchvision import transforms as T
        from torchvision.models.detection import fasterrcnn_resnet50_fpn, ssd300_vgg16

        self.torch = torch
        torch.set_num_threads(int(os.getenv("DETECTION_CPU_THREADS", "2")))
        requested = os.getenv("DETECTION_DEVICE", "auto").strip().lower()
        self.device = torch.device("cuda" if requested != "cpu" and torch.cuda.is_available() else "cpu")
        arch = spec["arch"]
        num_classes = int(spec.get("numClasses", 7))
        if arch == "faster_rcnn_r50_c4":
            model = _build_faster_rcnn_r50_c4(num_classes=num_classes)
        elif arch == "ssd300_vgg16":
            model = ssd300_vgg16(weights=None, weights_backbone=None, num_classes=num_classes)
        elif arch == "fpn_r50_fpn":
            model = fasterrcnn_resnet50_fpn(weights=None, weights_backbone=None, num_classes=num_classes)
        else:
            raise ValueError(f"Unsupported classic_cnn arch: {arch}")

        ckpt_path = Path(spec["checkpointPath"]).resolve()
        loaded = torch.load(ckpt_path, map_location="cpu", weights_only=False)
        state = loaded["model"] if isinstance(loaded, dict) and "model" in loaded else loaded
        model.load_state_dict(state, strict=True)
        self.model = model.to(self.device).eval()
        self.to_tensor = T.ToTensor()
        self.last_inference_ms = None

    def predict(self, image: Image.Image, threshold: float = 0.5):
        image = _prepare_image(image, threshold)
        tensor = self.to_tensor(image).to(self.device)
        if self.device.type == "cuda":
            self.torch.cuda.synchronize()
        started = time.perf_counter()
        with self.torch.inference_mode():
            outputs = self.model([tensor])
        if self.device.type == "cuda":
            self.torch.cuda.synchronize()
        self.last_inference_ms = (time.perf_counter() - started) * 1000
        out = outputs[0]
        raw_labels = out["labels"].cpu().numpy().astype(np.int64)
        raw_boxes = out["boxes"].cpu().numpy().astype(np.float32)
        raw_scores = out["scores"].cpu().numpy().astype(np.float32)
        valid = (raw_labels >= 1) & (raw_labels <= 6)
        labels = (raw_labels[valid] - 1)[None, :]
        boxes = raw_boxes[valid][None, :, :]
        scores = np.clip(raw_scores[valid], 0.0, 1.0)[None, :]
        return annotate(image, labels, boxes, scores, threshold)

    def detect_bytes(self, content: bytes, threshold: float = 0.5):
        with Image.open(io.BytesIO(content)) as image:
            return self.predict(image, threshold)


class YoloEngine:
    def __init__(self, spec: dict):
        import torch
        from ultralytics import YOLO

        self.torch = torch
        torch.set_num_threads(int(os.getenv("DETECTION_CPU_THREADS", "2")))
        requested = os.getenv("DETECTION_DEVICE", "auto").strip().lower()
        self.device = torch.device("cuda" if requested != "cpu" and torch.cuda.is_available() else "cpu")
        self.yolo_device = 0 if self.device.type == "cuda" else "cpu"
        ckpt_path = str(Path(spec["checkpointPath"]).resolve())
        self.imgsz = int(spec.get("imgsz", 640))
        self.model = YOLO(ckpt_path)
        self.last_inference_ms = None

    def predict(self, image: Image.Image, threshold: float = 0.5):
        image = _prepare_image(image, threshold)
        if self.device.type == "cuda":
            self.torch.cuda.synchronize()
        started = time.perf_counter()
        results = self.model.predict(
            source=image,
            imgsz=self.imgsz,
            conf=max(float(threshold), 1e-4),
            device=self.yolo_device,
            verbose=False,
        )
        if self.device.type == "cuda":
            self.torch.cuda.synchronize()
        self.last_inference_ms = (time.perf_counter() - started) * 1000
        if not results or results[0].boxes is None or len(results[0].boxes) == 0:
            empty_boxes = np.zeros((1, 0, 4), dtype=np.float32)
            empty_scores = np.zeros((1, 0), dtype=np.float32)
            empty_labels = np.zeros((1, 0), dtype=np.int64)
            return annotate(image, empty_labels, empty_boxes, empty_scores, threshold)
        b = results[0].boxes
        labels = b.cls.cpu().numpy().astype(np.int64)[None, :]
        boxes = b.xyxy.cpu().numpy().astype(np.float32)[None, :, :]
        scores = np.clip(b.conf.cpu().numpy().astype(np.float32), 0.0, 1.0)[None, :]
        return annotate(image, labels, boxes, scores, threshold)

    def detect_bytes(self, content: bytes, threshold: float = 0.5):
        with Image.open(io.BytesIO(content)) as image:
            return self.predict(image, threshold)


class DeimExtraEngine:
    def __init__(self, spec: dict):
        import torch
        from torchvision import transforms as T

        deim_root = Path(spec.get("sourceDir") or "/lunwen1/DEIMv2").resolve()
        config_path = Path(spec["configPath"]).resolve()
        ckpt_path = Path(spec["checkpointPath"]).resolve()

        self.torch = torch
        torch.set_num_threads(int(os.getenv("DETECTION_CPU_THREADS", "2")))
        requested = os.getenv("DETECTION_DEVICE", "auto").strip().lower()
        self.device = torch.device("cuda" if requested != "cpu" and torch.cuda.is_available() else "cpu")

        # Isolate sys.modules['engine*'] so /lunwen1/DEIMv2 does not collide with /opt/model-source.
        saved_modules = {k: v for k, v in sys.modules.items() if k == "engine" or k.startswith("engine.")}
        for k in list(saved_modules.keys()):
            sys.modules.pop(k, None)
        saved_path = list(sys.path)
        try:
            sys.path.insert(0, str(deim_root))
            from engine.core import YAMLConfig

            cfg = YAMLConfig(str(config_path))
            # Ensure backbone never tries to download pretrained weights during inference instantiation.
            for key in ("HGNetv2", "PResNet"):
                if isinstance(cfg.yaml_cfg.get(key), dict):
                    cfg.yaml_cfg[key]["pretrained"] = False

            loaded = torch.load(ckpt_path, map_location="cpu", weights_only=False)
            if isinstance(loaded, dict) and "ema" in loaded and isinstance(loaded["ema"], dict) and "module" in loaded["ema"]:
                state = loaded["ema"]["module"]
            elif isinstance(loaded, dict) and "model" in loaded:
                state = loaded["model"]
            else:
                state = loaded

            self.model = cfg.model.cpu().eval()
            self.model.load_state_dict(state, strict=True)
            self.model = self.model.to(self.device).eval()
            self.postprocessor = cfg.postprocessor.to(self.device).eval().deploy()
        finally:
            for k in list(sys.modules.keys()):
                if k == "engine" or k.startswith("engine."):
                    sys.modules.pop(k, None)
            sys.modules.update(saved_modules)
            sys.path[:] = saved_path

        input_size = int(spec.get("inputSize", 640))
        if spec.get("normalize", False):
            self.transform = T.Compose([
                T.Resize((input_size, input_size)),
                T.ToTensor(),
                T.Normalize([0.485, 0.456, 0.406], [0.229, 0.224, 0.225]),
            ])
        else:
            self.transform = T.Compose([
                T.Resize((input_size, input_size)),
                T.ToTensor(),
            ])
        self.last_inference_ms = None

    def predict(self, image: Image.Image, threshold: float = 0.5):
        image = _prepare_image(image, threshold)
        tensor = self.transform(image)[None].to(self.device)
        size = self.torch.tensor([image.size], dtype=self.torch.int64, device=self.device)
        if self.device.type == "cuda":
            self.torch.cuda.synchronize()
        started = time.perf_counter()
        with self.torch.inference_mode():
            raw = self.model(tensor)
            labels, boxes, scores = self.postprocessor(raw, size)
        if self.device.type == "cuda":
            self.torch.cuda.synchronize()
        self.last_inference_ms = (time.perf_counter() - started) * 1000
        return annotate(image, labels.cpu().numpy() - 1, boxes.cpu().numpy(), scores.cpu().numpy(), threshold)

    def detect_bytes(self, content: bytes, threshold: float = 0.5):
        with Image.open(io.BytesIO(content)) as image:
            return self.predict(image, threshold)


def _instantiate_engine(spec: dict):
    family = spec["family"]
    if family == "classic_cnn":
        return ClassicCnnEngine(spec)
    if family == "yolo":
        return YoloEngine(spec)
    if family == "deim":
        return DeimExtraEngine(spec)
    raise ValueError(f"Unsupported extra model family: {family}")


class ExtraModelRegistry:
    """Lazy-loading LRU cache for extra detection models."""

    def __init__(self, manifest_path: str, max_loaded: int | None = None):
        path = Path(manifest_path).resolve()
        data = json.loads(path.read_text(encoding="utf-8"))
        if data.get("schemaVersion") != 1 or not isinstance(data.get("models"), list):
            raise ValueError("Unexpected extra models manifest")
        self.max_loaded = max(1, int(max_loaded or os.getenv("DETECTION_EXTRA_MODEL_CACHE_SIZE", "2")))
        self.specs: dict[int, dict] = {}
        self.revisions: dict[int, str] = {}
        self._cache: OrderedDict[int, object] = OrderedDict()

        for entry in data["models"]:
            model_id = int(entry["modelId"])
            if model_id <= 0 or model_id in self.specs:
                raise ValueError(f"Invalid or duplicate extra modelId: {model_id}")
            if entry.get("classNames", NAMES) != NAMES:
                raise ValueError(f"Unexpected classNames for modelId={model_id}")
            ckpt = Path(entry["checkpointPath"]).resolve()
            if not ckpt.is_file():
                raise ValueError(f"Missing checkpoint for modelId={model_id}: {ckpt}")
            expected_sha = entry.get("checkpointSha256")
            actual_sha = sha256_file(ckpt)
            if expected_sha and actual_sha != expected_sha:
                raise ValueError(f"Checkpoint SHA-256 mismatch for modelId={model_id}")
            if entry["family"] == "deim":
                cfg = Path(entry["configPath"]).resolve()
                if not cfg.is_file():
                    raise ValueError(f"Missing DEIM config for modelId={model_id}: {cfg}")
            self.specs[model_id] = entry
            self.revisions[model_id] = actual_sha

    def _get_engine(self, model_id: int):
        engine = self._cache.get(model_id)
        if engine is not None:
            self._cache.move_to_end(model_id)
            return engine
        while len(self._cache) >= self.max_loaded:
            evicted_id, _ = self._cache.popitem(last=False)
            logging.info("Evicting extra detection model from RAM cache: model_id=%s", evicted_id)
            gc.collect()
        spec = self.specs[model_id]
        started = time.perf_counter()
        logging.info("Loading extra detection model: model_id=%s family=%s arch=%s", model_id, spec["family"], spec.get("arch"))
        engine = _instantiate_engine(spec)
        logging.info("Loaded extra detection model: model_id=%s elapsed_ms=%.1f", model_id, (time.perf_counter() - started) * 1000)
        self._cache[model_id] = engine
        return engine

    def make_detector(self, model_id: int):
        def detect(content: bytes, threshold: float = 0.5):
            return self._get_engine(model_id).detect_bytes(content, threshold)
        return detect
