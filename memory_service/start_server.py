from pathlib import Path
import sys

if __name__ == "__main__":
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
    import uvicorn
    from memory_service.main import app
    print("Starting local memory service on port 8081...")
    uvicorn.run(app, host="127.0.0.1", port=8081)
