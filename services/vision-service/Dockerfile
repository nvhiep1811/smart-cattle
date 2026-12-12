# ==================================================
# Stage 1: Build Python FastAPI Dependencies
# ==================================================
FROM python:3.12.16-slim AS builder

WORKDIR /app

# The uv cache is mounted separately from the project filesystem; use copies
# explicitly so builds do not emit hardlink fallback warnings.
ENV UV_LINK_MODE=copy

# Retain the existing native build tools until the Linux image gate is verified.
RUN apt-get update && apt-get install -y --no-install-recommends \
    build-essential \
    curl \
    && rm -rf /var/lib/apt/lists/*

# Install a fixed uv version for reproducible builds
COPY --from=ghcr.io/astral-sh/uv:0.13.6 /uv /uv

# Cache the locked FastAPI / ONNX Runtime / NumPy / Pillow dependencies.
COPY pyproject.toml uv.lock README.md ./
RUN --mount=type=cache,target=/root/.cache/uv,sharing=locked \
    /uv sync --frozen --no-dev --no-install-project --no-editable

# Copy source code and install project
COPY src ./src
RUN --mount=type=cache,target=/root/.cache/uv,sharing=locked \
    /uv sync --frozen --no-dev --no-editable

# ==================================================
# Stage 2: Production Runtime
# ==================================================
FROM python:3.12.16-slim AS runner

WORKDIR /app

# NumPy/Pillow/ONNX wheels do not need the removed OpenCV GL/GLib stack.
RUN apt-get update && apt-get install -y --no-install-recommends \
    curl \
    && apt-get install -y --only-upgrade --no-install-recommends \
        libc-bin libc6 libssl3t64 libzstd1 openssl openssl-provider-legacy \
    && rm -rf /var/lib/apt/lists/*

# Create non-root system user
RUN groupadd -r smartcattle && useradd -r -g smartcattle smartcattle
USER smartcattle:smartcattle

# The non-editable wheel is the sole production code/model source.
COPY --from=builder --chown=smartcattle:smartcattle /app/.venv /app/.venv

# Keep Compose's existing absolute model paths without copying the assets twice.
# A dev source bind mount can cover /app/src; prod's model-only mount still works.
USER root
RUN mkdir -p /app/src/vision_service && \
    ln -s /app/.venv/lib/python3.12/site-packages/vision_service/models /app/src/vision_service/models && \
    chown -R smartcattle:smartcattle /app/src
USER smartcattle:smartcattle

ENV PATH="/app/.venv/bin:$PATH"
# Uvicorn imports the wheel unless Compose mounts a real source package here.
# In dev this preserves the existing --reload command and source bind mount.
ENV UVICORN_APP_DIR="/app/src"
ENV PYTHONUNBUFFERED=1

EXPOSE 8000

HEALTHCHECK --interval=15s --timeout=5s --retries=3 --start-period=10s \
  CMD curl -f http://localhost:8000/api/v1/ai/health || exit 1

CMD ["uvicorn", "vision_service.main:app", "--host", "0.0.0.0", "--port", "8000"]
