"""Vision application factory; the service entrypoint supplies the ONNX backend."""

from contextlib import asynccontextmanager
from collections.abc import Callable

from fastapi import Depends, FastAPI, File, Request, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.security import APIKeyHeader
from starlette.concurrency import run_in_threadpool
from starlette.exceptions import HTTPException

from .boundary import VisionBoundary
from .config import Settings
from .errors import VisionError, error_response
from .inference import InferenceBackend, InferenceRuntime
from .scope_gate import ScopeGateBackend
from .schemas import DiagnosisResponse, ErrorResponse


def create_app(settings: Settings | None = None, *,
               backend_factory: Callable[[], InferenceBackend | None] | None = None,
               gate_factory: Callable[[], ScopeGateBackend | None] | None = None) -> FastAPI:
    settings = settings or Settings.from_env()
    runtime = InferenceRuntime(backend_factory or (lambda: None), gate_factory=gate_factory,
                               input_gate_mode=settings.input_gate_mode)

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        await runtime.start()
        try:
            yield
        finally:
            await runtime.stop()

    app = FastAPI(
        title="SmartCattle Skin Disease Support Service",
        description="Preliminary image-based support limited to LSD and HEALTHY.",
        version="0.1.0",
        lifespan=lifespan,
    )
    app.state.inference = runtime
    app.add_middleware(VisionBoundary, settings=settings)
    service_token = APIKeyHeader(name='X-Service-Token', scheme_name='ServiceToken', auto_error=False)

    @app.exception_handler(VisionError)
    async def vision_error(request: Request, exc: VisionError):
        return error_response(exc.status, exc.code, exc.message)

    @app.exception_handler(RequestValidationError)
    async def validation_error(request: Request, exc: RequestValidationError):
        return error_response(422, 'INVALID_REQUEST', 'A single image file is required.')

    @app.exception_handler(HTTPException)
    async def http_error(request: Request, exc: HTTPException):
        return error_response(exc.status_code, 'INVALID_REQUEST', 'Request could not be processed.')

    @app.exception_handler(Exception)
    async def internal_error(request: Request, exc: Exception):
        return error_response(500, 'INTERNAL_ERROR', 'Request could not be completed.')

    @app.get("/health")
    @app.get("/api/v1/ai/health")
    def health():
        return {"status": "UP", "service": "vision-service"}

    @app.get("/api/v1/ai/ready", responses={503: {'model': ErrorResponse}})
    def ready():
        if runtime.backend is None:
            return error_response(503, 'MODEL_NOT_READY', 'Inference model is not available.')
        if not settings.service_token:
            return error_response(503, 'SERVICE_NOT_CONFIGURED', 'Inference service is not configured.')
        if settings.input_gate_mode == 'ENFORCE' and runtime.gate is None:
            return error_response(503, 'INPUT_GATE_NOT_READY', 'Image input verification is not available.')
        return {'status': 'READY', 'service': 'vision-service'}

    @app.post('/api/v1/ai/diagnose', dependencies=[Depends(service_token)], response_model=DiagnosisResponse,
              responses={status: {'description': description, 'model': ErrorResponse} for status, description in {
                  400: 'Invalid image', 401: 'Invalid service authentication', 408: 'Request body receive timeout',
                  413: 'Byte or pixel limit exceeded',
                  415: 'Unsupported image format', 422: 'Invalid multipart request, image outside scope or uncertain scope',
                  500: 'Inference failed', 503: 'Not configured, model unavailable or service busy',
              }.items()})
    async def diagnose(request: Request, file: UploadFile = File(...)):
        form = await request.form()
        try:
            if len(form.multi_items()) != 1 or form.multi_items()[0][0] != 'file':
                raise VisionError(422, 'INVALID_REQUEST', 'Exactly one image file is required.')
            contents = await file.read(settings.max_file_bytes + 1)
            if len(contents) > settings.max_file_bytes:
                raise VisionError(413, 'IMAGE_TOO_LARGE', 'Image exceeds the file byte limit.')
            return await run_in_threadpool(runtime.predict, contents, file.content_type, settings.max_pixels)
        finally:
            await form.close()

    return app
