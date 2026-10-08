"""Model-independent port. No artifact loader or fake runtime model."""

import logging
from collections.abc import Callable, Mapping
from time import perf_counter
from typing import Protocol

from PIL import Image
from starlette.concurrency import run_in_threadpool

from .errors import VisionError
from .images import decode_image
from .schemas import BackendPrediction, DiagnosisData, DiagnosisResponse, InputAssessment
from .assessment_policy import assess
from .scope_gate import ScopeDecision, ScopeGateBackend
from .screening_guidance import build_screening_guidance

logger = logging.getLogger(__name__)


class InferenceBackend(Protocol):
    def predict(self, image: Image.Image) -> Mapping[str, object]: ...
    def close(self) -> None: ...


class InferenceRuntime:
    def __init__(self, factory: Callable[[], InferenceBackend | None], *,
                 gate_factory: Callable[[], ScopeGateBackend | None] | None = None, input_gate_mode='OFF'):
        if input_gate_mode not in {'OFF', 'ENFORCE'}:
            raise ValueError('Unknown input gate mode')
        self.factory = factory
        self.backend: InferenceBackend | None = None
        self.gate_factory, self.input_gate_mode = gate_factory, input_gate_mode
        self.gate: ScopeGateBackend | None = None

    async def start(self):
        try:
            self.backend = await run_in_threadpool(self.factory)
        except Exception:
            # Artifact paths, credentials and exception messages are not logged.
            logger.error('Inference backend initialization failed; readiness remains unavailable.')
            self.backend = None
        if self.input_gate_mode == 'ENFORCE':
            try:
                self.gate = await run_in_threadpool(self.gate_factory) if self.gate_factory else None
            except Exception:
                logger.error('Scope gate initialization failed; readiness remains unavailable.')
                self.gate = None

    async def stop(self):
        backend, self.backend = self.backend, None
        gate, self.gate = self.gate, None
        for resource in (gate, backend):
            if resource is None:
                continue
            try:
                await run_in_threadpool(resource.close)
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
                input_assessment = InputAssessment(status='NOT_CHECKED', gateModelVersion=None, gatePolicyVersion=None)
                if self.input_gate_mode == 'ENFORCE':
                    gate = self.gate
                    if gate is None:
                        raise VisionError(503, 'INPUT_GATE_NOT_READY', 'Image input verification is not available.')
                    decision = gate.policy.decide(gate.predict(image))
                    if decision == ScopeDecision.OUT_OF_SCOPE:
                        raise VisionError(422, 'IMAGE_OUT_OF_SCOPE', 'Please provide a real cattle or cattle skin image.')
                    if decision == ScopeDecision.UNCERTAIN:
                        raise VisionError(422, 'IMAGE_SCOPE_UNCERTAIN', 'Please retake a clearer cattle or cattle skin image.')
                    input_assessment = InputAssessment(status='ACCEPTED', gateModelVersion=gate.model_version,
                                                       gatePolicyVersion=gate.policy_version)
                prediction = BackendPrediction.model_validate(backend.predict(image))
                assessment = assess(prediction, prediction.quality_metrics, getattr(backend, 'assessment_policy', None))
                healthy = prediction.predicted_label == 'HEALTHY'
                return DiagnosisResponse(data=DiagnosisData(
                    **prediction.model_dump(exclude={'quality_metrics'}),
                    disease_name='Healthy image label' if healthy else 'Lumpy skin disease (LSD)',
                    description=('The image was assigned the HEALTHY label within the evaluated two-label model.'
                                 if healthy else 'The image was assigned the LSD label; veterinary assessment is needed.'),
                    is_healthy=healthy,
                    processing_time_ms=round((perf_counter() - started) * 1000, 3),
                    disclaimer='Preliminary image-based support only; not a clinical diagnosis or treatment recommendation.',
                    assessment=assessment,
                    inputAssessment=input_assessment,
                    screeningGuidance=build_screening_guidance(prediction, assessment, input_assessment),
                ))
            except VisionError:
                raise
            except Exception as exc:
                logger.error('Inference failed or produced an invalid response.')
                raise VisionError(500, 'INFERENCE_FAILED', 'Image assessment could not be completed.') from exc
        finally:
            image.close()
