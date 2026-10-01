"""Model-independent port. No artifact loader or fake runtime model."""

import logging
from collections.abc import Callable, Mapping
from time import perf_counter
from typing import Protocol

from PIL import Image
from starlette.concurrency import run_in_threadpool

from .errors import VisionError
from .images import decode_image
from .schemas import DiagnosisData, DiagnosisResponse, Prediction

logger = logging.getLogger(__name__)


class InferenceBackend(Protocol):
    def predict(self, image: Image.Image) -> Mapping[str, object]: ...
    def close(self) -> None: ...


class InferenceRuntime:
    def __init__(self, factory: Callable[[], InferenceBackend | None]):
        self.factory = factory
        self.backend: InferenceBackend | None = None

    async def start(self):
        try:
            self.backend = await run_in_threadpool(self.factory)
        except Exception:
            # Artifact paths, credentials and exception messages are not logged.
            logger.error('Inference backend initialization failed; readiness remains unavailable.')
            self.backend = None

    async def stop(self):
        backend, self.backend = self.backend, None
        if backend is not None:
            try:
                await run_in_threadpool(backend.close)
            except Exception:
                logger.error('Inference backend cleanup failed.')

    def predict(self, contents: bytes, mime: str | None, max_pixels: int) -> DiagnosisResponse:
        started = perf_counter()
        # Invalid images keep their input-error classification, even without a model.
        image = decode_image(contents, mime, max_pixels=max_pixels)
        try:
            backend = self.backend
            if backend is None:
                raise VisionError(503, 'MODEL_NOT_READY', 'Inference model is not available.')
            try:
                prediction = Prediction.model_validate(backend.predict(image))
                healthy = prediction.predicted_label == 'HEALTHY'
                return DiagnosisResponse(data=DiagnosisData(
                    **prediction.model_dump(),
                    disease_name='Healthy image label' if healthy else 'Lumpy skin disease (LSD)',
                    description=('The image was assigned the HEALTHY label within the evaluated two-label model.'
                                 if healthy else 'The image was assigned the LSD label; veterinary assessment is needed.'),
                    is_healthy=healthy,
                    processing_time_ms=round((perf_counter() - started) * 1000, 3),
                    disclaimer='Preliminary image-based support only; not a clinical diagnosis or treatment recommendation.',
                ))
            except VisionError:
                raise
            except Exception as exc:
                logger.error('Inference failed or produced an invalid response.')
                raise VisionError(500, 'INFERENCE_FAILED', 'Image assessment could not be completed.') from exc
        finally:
            image.close()
