"""Runtime entrypoint for the protected vision service."""

from .application import create_app
from .onnx_backend import create_default_backend
from .onnx_scope_gate import create_scope_gate
from .config import Settings

settings = Settings.from_env()
app = create_app(settings, backend_factory=create_default_backend, gate_factory=lambda: create_scope_gate(settings))


def start():
    import uvicorn

    uvicorn.run("vision_service.main:app", host="0.0.0.0", port=8000)


if __name__ == "__main__":
    start()
