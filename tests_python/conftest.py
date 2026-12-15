import sys
from pathlib import Path


ROOT_DIR = Path(__file__).resolve().parents[1]
for source_dir in (ROOT_DIR / 'python/asr', ROOT_DIR / 'python/shared', ROOT_DIR / 'python/worker', ROOT_DIR):
    if str(source_dir) not in sys.path:
        sys.path.insert(0, str(source_dir))


import pytest


@pytest.fixture(autouse=True)
def isolate_memory_receipts(request, monkeypatch, tmp_path):
    if not request.node.path.name.startswith("test_memory_"):
        yield
        return
    import importlib.util, inspect
    if importlib.util.find_spec("fastapi") is None:
        if "isolate_memory_receipts" in inspect.signature(request.function).parameters:
            pytest.importorskip("fastapi")
        yield
        return
    import threading
    from memory_service import main
    from memory_service.write_receipts import MemoryWriter
    lock = threading.Lock()
    writer = MemoryWriter(tmp_path / "receipt-store", lambda: main.memory_instance, lock)
    monkeypatch.setattr(main, "memory_write_lock", lock)
    monkeypatch.setattr(main, "memory_writer", writer)
    try:
        yield writer
    finally:
        writer.close()
