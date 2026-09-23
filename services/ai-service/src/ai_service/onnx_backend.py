"""ONNX Runtime inference backend for cattle skin disease classification."""

import json
import logging
import os
from collections.abc import Mapping
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image

logger = logging.getLogger(__name__)


class OnnxInferenceBackend:
    """InferenceBackend implementation using ONNX Runtime CPU execution."""

    def __init__(
        self,
        session: ort.InferenceSession,
        metadata: Mapping[str, object],
    ):
        self.session: ort.InferenceSession | None = session
        self.metadata = metadata
        self.input_name = session.get_inputs()[0].name
        self.output_name = session.get_outputs()[0].name
        self.model_version = str(metadata.get("model_version", "1.0.0")).strip() or "1.0.0"

        input_cfg = metadata.get("input", {})
        if isinstance(input_cfg, Mapping):
            self.resize_size = int(input_cfg.get("resize", 256))
            self.crop_size = int(input_cfg.get("crop", 224))
            mean_val = input_cfg.get("mean", [0.485, 0.456, 0.406])
            std_val = input_cfg.get("std", [0.229, 0.224, 0.225])
            self.mean = np.array(mean_val, dtype=np.float32)
            self.std = np.array(std_val, dtype=np.float32)
        else:
            self.resize_size = 256
            self.crop_size = 224
            self.mean = np.array([0.485, 0.456, 0.406], dtype=np.float32)
            self.std = np.array([0.229, 0.224, 0.225], dtype=np.float32)

        decision_cfg = metadata.get("decision", {})
        if isinstance(decision_cfg, Mapping):
            self.threshold = float(decision_cfg.get("lsd_probability_threshold", 0.5))
        else:
            self.threshold = 0.5

    @classmethod
    def from_files(cls, model_path: Path | str, metadata_path: Path | str) -> "OnnxInferenceBackend":
        model_p = Path(model_path)
        meta_p = Path(metadata_path)

        if not model_p.is_file():
            raise FileNotFoundError(f"ONNX model file not found: {model_p}")
        if not meta_p.is_file():
            raise FileNotFoundError(f"Model metadata file not found: {meta_p}")

        with open(meta_p, "r", encoding="utf-8") as f:
            metadata = json.load(f)

        session_opts = ort.SessionOptions()
        session_opts.intra_op_num_threads = int(os.getenv("AI_ONNX_THREADS", "1"))
        session_opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL

        session = ort.InferenceSession(
            str(model_p),
            sess_options=session_opts,
            providers=["CPUExecutionProvider"],
        )
        return cls(session=session, metadata=metadata)

    def preprocess(self, image: Image.Image) -> np.ndarray:
        """Preprocess PIL Image matching ImageNet transform (Resize shorter edge -> CenterCrop)."""
        img = image.convert("RGB")
        w, h = img.size
        if w < h:
            new_w = self.resize_size
            new_h = int(round(h * (self.resize_size / w)))
        else:
            new_h = self.resize_size
            new_w = int(round(w * (self.resize_size / h)))

        img_resized = img.resize((new_w, new_h), resample=Image.Resampling.BILINEAR)

        left = (new_w - self.crop_size) // 2
        top = (new_h - self.crop_size) // 2
        img_cropped = img_resized.crop((left, top, left + self.crop_size, top + self.crop_size))

        arr = np.asarray(img_cropped, dtype=np.float32) / 255.0
        arr = (arr - self.mean) / self.std
        arr = arr.transpose((2, 0, 1))
        return np.expand_dims(arr, axis=0)

    def predict(self, image: Image.Image) -> Mapping[str, object]:
        """Perform model forward pass and map probabilities to Prediction payload."""
        if self.session is None:
            raise RuntimeError("Inference session has been closed.")

        tensor = self.preprocess(image)
        outputs = self.session.run([self.output_name], {self.input_name: tensor})
        logits = outputs[0]

        # Numerically stable softmax
        exp_logits = np.exp(logits - np.max(logits, axis=-1, keepdims=True))
        probs = exp_logits / np.sum(exp_logits, axis=-1, keepdims=True)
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
        backend = OnnxInferenceBackend.from_files(model_path, meta_path)
        logger.info("Initialized ONNX inference backend (model=%s, version=%s)", model_path.name, backend.model_version)
        return backend
    except Exception:
        logger.exception("Failed to initialize ONNX inference backend.")
        return None
