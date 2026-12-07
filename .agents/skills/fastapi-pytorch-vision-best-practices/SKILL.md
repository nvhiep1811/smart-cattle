---
name: fastapi-pytorch-vision-best-practices
description: SmartCattle FastAPI and ONNX Runtime inference standards; use for Vision implementation and review. PyTorch belongs to training/export, not the deployed runtime.
---

# SmartCattle Vision Engineering

## Source of truth
Read `services/vision-service/pyproject.toml`, `services/vision-service/src/vision_service/application.py`, the neighboring `schemas.py` and `config.py`, and the relevant backend and tests before changing behavior. The skill name is retained for compatibility with existing references.

## Runtime and model scope
- Python 3.12+, FastAPI, ONNX Runtime, NumPy, Pillow; use the lockfile for exact dependencies. Do not add Torch, TorchVision, OpenCV or an object-storage SDK to production merely because training uses them.
- PyTorch/pretrained networks may be used in explicitly approved training/export workflows, separate from deployment dependencies.
- Disease classification is limited to `LSD` and `HEALTHY`. It does not diagnose ringworm, mange or every skin disease. A HEALTHY prediction does not exclude other diseases.
- The scope gate is a separate artifact/policy. Respect the configured mode and readiness behavior; never bypass rejection or silently enable enforcement.
- Confidence is a model score, not a calibrated clinical probability. Preserve assessment, input assessment, screening guidance and veterinary-review limitations.

## Lifecycle and resource boundaries
- Use the existing application factory, lifespan-managed InferenceRuntime and backend interfaces. Load validated artifacts once, not per request.
- Preserve metadata/hash/policy validation and preprocessing parity with training/export. Do not assume input size, class order, normalization or thresholds.
- Keep CPU inference off the async event loop using the existing bounded runtime and threadpool path.
- Bound actual request bytes, image bytes, decoded pixels, dimensions, resize allocation and concurrent work. Keep finite-value and output validation.
- Authenticate internal POST requests with the existing service-token boundary before multipart processing. Do not log tokens or image contents.
- Core handles user/farm authorization and persistence. Vision accepts the existing bounded multipart image upload; do not invent a remote-URL or R2-fetch endpoint.

## Contracts and verification
- Preserve the typed contracts in `schemas.py` and Core's existing Vision client; do not replace them with a four-field demonstration response.
- Preserve documented status/error codes, sanitized failures and fail-closed readiness.
- Test invalid/oversized images, scope rejection/uncertainty, non-finite output, unavailable artifacts, service authentication and concurrency, as relevant.
- Run the existing service tests and artifact/runtime compatibility checks for the changed behavior. Distinguish fake-backend tests from actual ONNX inference; do not claim clinical validation from unit tests.
