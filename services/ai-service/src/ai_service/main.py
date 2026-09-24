"""Runtime entrypoint for the protected vision service."""

from .application import create_app
from .onnx_backend import create_default_backend

app = create_app(backend_factory=create_default_backend)


def start():
    import uvicorn

    uvicorn.run("ai_service.main:app", host="0.0.0.0", port=8000)


if __name__ == "__main__":
    start()
