"""Runtime entrypoint for the protected vision service."""

from .application import create_app

app = create_app()


def start():
    import uvicorn

    uvicorn.run("ai_service.main:app", host="0.0.0.0", port=8000)


if __name__ == "__main__":
    start()
