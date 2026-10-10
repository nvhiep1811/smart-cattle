"""Tests for OnnxInferenceBackend and end-to-end ONNX inference integration."""

import io
import os
import unittest
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient
from PIL import Image

from ai_service.application import create_app
from ai_service.config import Settings
from ai_service.onnx_backend import OnnxInferenceBackend, create_default_backend
from ai_service.schemas import BackendPrediction


def create_test_image(size=(320, 240), color=(150, 120, 90)) -> bytes:
    buf = io.BytesIO()
    with Image.new("RGB", size, color=color) as img:
        img.save(buf, format="JPEG")
    return buf.getvalue()


class OnnxBackendTest(unittest.TestCase):
    def setUp(self):
        self.backend = create_default_backend()
        self.assertIsNotNone(self.backend, "Default ONNX backend should successfully initialize with packaged artifacts.")

    def tearDown(self):
        if self.backend:
            self.backend.close()

    def test_metadata_and_shapes_loaded_properly(self):
        self.assertEqual(self.backend.model_version, "1.0.0")
        self.assertEqual(self.backend.crop_size, 224)
        self.assertEqual(self.backend.resize_size, 256)
        self.assertAlmostEqual(self.backend.threshold, 0.47, places=2)
        self.assertEqual(self.backend.input_name, "images")
        self.assertEqual(self.backend.output_name, "logits")

    def test_preprocess_produces_correct_tensor_shape_and_dtype(self):
        with Image.new("RGB", (400, 300), color=(100, 150, 200)) as img:
            tensor = self.backend.preprocess(img)
            self.assertEqual(tensor.shape, (1, 3, 224, 224))
            self.assertEqual(tensor.dtype, "float32")

    def test_predict_returns_valid_prediction_schema(self):
        with Image.new("RGB", (256, 256), color=(128, 128, 128)) as img:
            raw = self.backend.predict(img)
            self.assertIn("predicted_label", raw)
            self.assertIn("confidence", raw)
            self.assertIn("model_version", raw)

            # Strictly validates against Pydantic schema
            prediction = BackendPrediction.model_validate(raw)
            self.assertIn(prediction.predicted_label, ("LSD", "HEALTHY"))
            self.assertGreaterEqual(prediction.confidence, 0.0)
            self.assertLessEqual(prediction.confidence, 100.0)
            self.assertEqual(prediction.model_version, "1.0.0")

    def test_predict_multiple_aspect_ratios(self):
        aspect_ratios = [(224, 224), (500, 200), (150, 600), (1024, 768)]
        for size in aspect_ratios:
            with self.subTest(size=size), Image.new("RGB", size, color=(200, 100, 50)) as img:
                raw = self.backend.predict(img)
                self.assertIn(raw["predicted_label"], ("LSD", "HEALTHY"))

    def test_close_invalidates_session(self):
        backend = create_default_backend()
        backend.close()
        self.assertIsNone(backend.session)
        with Image.new("RGB", (224, 224)) as img, self.assertRaises(RuntimeError):
            backend.predict(img)

    def test_disable_model_via_environment_variable(self):
        with patch.dict(os.environ, {"AI_DISABLE_MODEL": "true"}):
            backend = create_default_backend()
            self.assertIsNone(backend)

    def test_missing_model_file_returns_none(self):
        with patch.dict(os.environ, {"AI_MODEL_PATH": "non_existent_file.onnx"}):
            backend = create_default_backend()
            self.assertIsNone(backend)


class OnnxEndToEndInferenceTest(unittest.TestCase):
    TOKEN = "onnx-test-token"

    def test_end_to_end_diagnose_success_with_real_model(self):
        settings = Settings(service_token=self.TOKEN)
        app = create_app(settings=settings, backend_factory=create_default_backend)

        with TestClient(app) as client:
            # 1. Readiness check
            ready_resp = client.get("/api/v1/ai/ready")
            self.assertEqual(ready_resp.status_code, 200)
            self.assertEqual(ready_resp.json(), {"status": "READY", "service": "ai-service"})

            # 2. Diagnose check with real image bytes
            image_payload = create_test_image()
            resp = client.post(
                "/api/v1/ai/diagnose",
                headers={"X-Service-Token": self.TOKEN},
                files={"file": ("cow_skin.jpg", image_payload, "image/jpeg")},
            )
            self.assertEqual(resp.status_code, 200)
            body = resp.json()
            self.assertEqual(body["code"], "SUCCESS")
            self.assertEqual(body["message"], "Image assessment completed.")

            data = body["data"]
            self.assertIn(data["predicted_label"], ("LSD", "HEALTHY"))
            self.assertGreaterEqual(data["confidence"], 0.0)
            self.assertLessEqual(data["confidence"], 100.0)
            self.assertEqual(data["model_version"], "1.0.0")
            self.assertIn(data["disease_name"], ("Healthy image label", "Lumpy skin disease (LSD)"))
            self.assertIsInstance(data["is_healthy"], bool)
            self.assertGreater(data["processing_time_ms"], 0.0)
            self.assertIn("Preliminary image-based support", data["disclaimer"])
