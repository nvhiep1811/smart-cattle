"""ONNX Runtime inference backend for cattle skin disease classification."""

import json
import logging
import os
import hashlib
from collections.abc import Mapping
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image

from .errors import VisionError
from .image_quality import measure_quality
from .assessment_policy import load_policy

logger = logging.getLogger(__name__)


def _unique_release_fields(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('Duplicate model release field')
        result[key] = value
    return result


def _validate_release(path: Path, *, model_sha256: str, metadata_sha256: str) -> None:
    """A release binds exact weights and metadata bytes, not their filenames."""
    with path.open('rb') as source:
        contents = source.read(16385)
    if not contents or len(contents) > 16384:
        raise ValueError('Invalid model release manifest size')
    release = json.loads(contents, object_pairs_hook=_unique_release_fields)
    if (not isinstance(release, dict)
            or set(release) != {'schema_version', 'model_sha256', 'metadata_sha256'}
            or type(release['schema_version']) is not int or release['schema_version'] != 1
            or release['model_sha256'] != model_sha256
            or release['metadata_sha256'] != metadata_sha256):
        raise ValueError('Unsupported model release or artifact checksum mismatch')


class OnnxInferenceBackend:
    """InferenceBackend implementation using ONNX Runtime CPU execution."""

    def __init__(
        self,
        session: ort.InferenceSession,
        metadata: Mapping[str, object],
        *,
        max_resize_pixels: int = 20_000_000,
    ):
        self.session: ort.InferenceSession | None = session
        self.metadata = metadata
        self.assessment_policy = None
        inputs, outputs = session.get_inputs(), session.get_outputs()
        if len(inputs) != 1 or len(outputs) != 1 or not isinstance(metadata, Mapping):
            raise ValueError("Unsupported ONNX model contract")
        self.input_name = inputs[0].name
        self.output_name = outputs[0].name
        self.model_version = str(metadata.get("model_version", "1.0.0")).strip() or "1.0.0"
        input_cfg, decision_cfg = metadata.get("input"), metadata.get("decision")
        if not isinstance(input_cfg, Mapping) or not isinstance(decision_cfg, Mapping):
            raise ValueError("Missing model preprocessing or decision metadata")
        if (metadata.get("classes") != ["healthy", "lumpy"]
                or metadata.get("class_to_idx") != {"healthy": 0, "lumpy": 1}
                or metadata.get("idx_to_label") != {"0": "HEALTHY", "1": "LSD"}
                or decision_cfg.get("positive_class") != "LSD"
                or decision_cfg.get("positive_class_index") != 1):
            raise ValueError("Unsupported model class mapping")
        self.resize_size, self.crop_size = input_cfg.get("resize"), input_cfg.get("crop")
        if (type(self.resize_size) is not int or type(self.crop_size) is not int
                or not 0 < self.crop_size <= self.resize_size
                or input_cfg.get("channels") != 3 or input_cfg.get("size") != self.crop_size):
            raise ValueError("Invalid preprocessing dimensions")
        self.mean = np.asarray(input_cfg.get("mean"), dtype=np.float32)
        self.std = np.asarray(input_cfg.get("std"), dtype=np.float32)
        self.threshold = float(decision_cfg.get("lsd_probability_threshold", float("nan")))
        if (self.mean.shape != (3,) or self.std.shape != (3,)
                or not np.isfinite(self.mean).all() or not np.isfinite(self.std).all()
                or not (self.std > 0).all() or not np.isfinite(self.threshold)
                or not 0 <= self.threshold <= 1):
            raise ValueError("Invalid normalization or decision threshold")
        self.max_resize_pixels = max_resize_pixels
        if type(max_resize_pixels) is not int or max_resize_pixels <= 0:
            raise ValueError("Resize pixel limit must be positive")
        if self.resize_size * self.resize_size > max_resize_pixels:
            raise ValueError("Model preprocessing exceeds the resize pixel limit")
        input_shape, output_shape = inputs[0].shape, outputs[0].shape
        # Only the batch dimension may be symbolic; spatial dimensions must match metadata.
        batch_ok = lambda value: value == 1 or value is None or isinstance(value, str)
        if (inputs[0].type != "tensor(float)" or outputs[0].type != "tensor(float)"
                or len(input_shape) != 4 or len(output_shape) != 2
                or not batch_ok(input_shape[0]) or not batch_ok(output_shape[0])
                or list(input_shape[1:]) != [3, self.crop_size, self.crop_size]
                or output_shape[1] != 2):
            raise ValueError("Model tensors do not match preprocessing and class metadata")

    @classmethod
    def from_files(cls, model_path: Path | str, metadata_path: Path | str, *,
                   release_manifest_path: Path | str | None = None) -> "OnnxInferenceBackend":
        """Load a verified release; custom releases require their own companion manifest."""
        model_p = Path(model_path)
        meta_p = Path(metadata_path)
        release_p = (Path(release_manifest_path) if release_manifest_path is not None
                     else meta_p.with_suffix('.release.json'))

        if not model_p.is_file():
            raise FileNotFoundError(f"ONNX model file not found: {model_p}")
        if not meta_p.is_file():
            raise FileNotFoundError(f"Model metadata file not found: {meta_p}")

        model_bytes = model_p.read_bytes()
        metadata_bytes = meta_p.read_bytes()
        model_hash = hashlib.sha256(model_bytes).hexdigest()
        metadata_hash = hashlib.sha256(metadata_bytes).hexdigest()
        _validate_release(release_p, model_sha256=model_hash, metadata_sha256=metadata_hash)
        metadata = json.loads(metadata_bytes)

        session_opts = ort.SessionOptions()
        session_opts.intra_op_num_threads = int(os.getenv("AI_ONNX_THREADS", "1"))
        session_opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL

        session = ort.InferenceSession(
            model_bytes,
            sess_options=session_opts,
            providers=["CPUExecutionProvider"],
        )
        backend = cls(session=session, metadata=metadata,
                      max_resize_pixels=int(os.getenv("AI_MAX_IMAGE_PIXELS", "20000000")))
        backend.assessment_policy = load_policy(meta_p.with_suffix('.assessment.json'), model_sha256=model_hash,
            metadata_sha256=metadata_hash)
        return backend

    def preprocess(self, image: Image.Image) -> np.ndarray:
        with self.preprocess_crop(image) as crop:
            return self._tensor_from_crop(crop)

    def preprocess_crop(self, image: Image.Image) -> Image.Image:
        """Preprocess PIL Image matching ImageNet transform (Resize shorter edge -> CenterCrop)."""
        w, h = image.size
        if w < h:
            new_w = self.resize_size
            new_h = int(self.resize_size * h / w)
        else:
            new_h = self.resize_size
            new_w = int(self.resize_size * w / h)

        if new_w * new_h > self.max_resize_pixels:
            raise VisionError(413, "IMAGE_TOO_LARGE", "Image exceeds the preprocessing pixel limit.")
        # Match TorchVision Resize(int) and CenterCrop, including odd dimensions.
        left = int(round((new_w - self.crop_size) / 2.0))
        top = int(round((new_h - self.crop_size) / 2.0))
        with image.convert("RGB") as img:
            with img.resize((new_w, new_h), resample=Image.Resampling.BILINEAR) as resized:
                return resized.crop((left, top, left + self.crop_size, top + self.crop_size))

    def _tensor_from_crop(self, crop: Image.Image) -> np.ndarray:
        arr = np.asarray(crop, dtype=np.float32) / 255.0
        arr = (arr - self.mean) / self.std
        arr = arr.transpose((2, 0, 1))
        return np.expand_dims(arr, axis=0)

    def predict(self, image: Image.Image) -> Mapping[str, object]:
        """Perform model forward pass and map probabilities to Prediction payload."""
        if self.session is None:
            raise RuntimeError("Inference session has been closed.")

        with self.preprocess_crop(image) as crop:
            tensor = self._tensor_from_crop(crop)
            quality = measure_quality(crop, min(image.size))
        if not np.isfinite(tensor).all():
            raise ValueError("Invalid preprocessed model input")
        outputs = self.session.run([self.output_name], {self.input_name: tensor})
        if len(outputs) != 1:
            raise ValueError("Invalid number of model outputs")
        logits = np.asarray(outputs[0])
        if (logits.shape != (1, 2) or not np.issubdtype(logits.dtype, np.floating)
                or not np.isfinite(logits).all()):
            raise ValueError("Invalid model logits")
        logits = logits.astype(np.float64)

        # Numerically stable softmax
        exp_logits = np.exp(logits - np.max(logits, axis=-1, keepdims=True))
        probs = exp_logits / np.sum(exp_logits, axis=-1, keepdims=True)
        if not np.isfinite(probs).all():
            raise ValueError("Invalid model probabilities")
        p_lsd = float(probs[0, 1])

        if p_lsd >= self.threshold:
            predicted_label = "LSD"
            confidence = round(p_lsd * 100, 2)
        else:
            predicted_label = "HEALTHY"
            confidence = round((1.0 - p_lsd) * 100, 2)

        confidence = max(0.0, min(100.0, float(confidence)))

        return {
            "predicted_label": predicted_label,
            "confidence": confidence,
            "model_version": self.model_version,
            "quality_metrics": quality.model_dump(),
        }

    def close(self) -> None:
        self.session = None


def create_default_backend() -> OnnxInferenceBackend | None:
    """Factory loading default ONNX model from environment or packaged models directory."""
    if os.getenv("AI_DISABLE_MODEL", "").lower() in ("1", "true", "yes"):
        logger.info("ONNX model backend explicitly disabled via AI_DISABLE_MODEL.")
        return None

    model_env = os.getenv("AI_MODEL_PATH")
    meta_env = os.getenv("AI_MODEL_METADATA_PATH")
    release_env = os.getenv("AI_MODEL_RELEASE_MANIFEST_PATH")

    if (model_env or meta_env or release_env) and not (model_env and meta_env):
        logger.error("Explicit model selection requires both AI_MODEL_PATH and AI_MODEL_METADATA_PATH; "
                     "backend remains unavailable.")
        return None

    model_path = Path(model_env) if model_env else Path(__file__).parent / "models" / "smartcattle_skin_1.0.0.onnx"
    meta_path = Path(meta_env) if meta_env else Path(__file__).parent / "models" / "smartcattle_skin_1.0.0.json"

    if not model_path.is_file() or not meta_path.is_file():
        logger.warning(
            "Default ONNX model artifacts not found (model=%s, meta=%s); backend remains unavailable.",
            model_path,
            meta_path,
        )
        return None

    try:
        backend = OnnxInferenceBackend.from_files(model_path, meta_path, release_manifest_path=release_env or None)
        logger.info("Initialized ONNX inference backend (model=%s, version=%s)", model_path.name, backend.model_version)
        return backend
    except Exception:
        logger.exception("Failed to initialize ONNX inference backend.")
        return None
