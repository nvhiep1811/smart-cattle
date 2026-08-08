# ==================================================
# Stage 1: Build Python FastAPI Dependencies
# ==================================================
FROM python:3.12-slim AS builder

WORKDIR /app

# Install system build dependencies for OpenCV & C extensions
RUN apt-get update && apt-get install -y --no-install-recommends \
    build-essential \
    curl \
    && rm -rf /var/lib/apt/lists/*

# Install uv package manager
COPY --from=ghcr.io/astral-sh/uv:latest /uv /uv

# Copy dependency files
COPY pyproject.toml uv.lock ./
COPY src ./src

# Create virtual environment and install packages
RUN /uv venv /app/.venv && \
    . /app/.venv/bin/activate && \
    /uv pip install --no-cache -r pyproject.toml

# ==================================================
# Stage 2: Production Runtime
# ==================================================
FROM python:3.12-slim AS runner

WORKDIR /app

# Install OpenCV runtime dependencies (libgl1, libglib2.0-0)
RUN apt-get update && apt-get install -y --no-install-recommends \
    libgl1 \
    libglib2.0-0 \
    curl \
    && rm -rf /var/lib/apt/lists/*

# Create non-root system user
RUN groupadd -r smartcattle && useradd -r -g smartcattle smartcattle
USER smartcattle:smartcattle

# Copy virtual environment and source code from builder
COPY --from=builder --chown=smartcattle:smartcattle /app/.venv /app/.venv
COPY --from=builder --chown=smartcattle:smartcattle /app/src /app/src

ENV PATH="/app/.venv/bin:$PATH"
ENV PYTHONPATH="/app/src"
ENV PYTHONUNBUFFERED=1

EXPOSE 8000

HEALTHCHECK --interval=15s --timeout=5s --retries=3 --start-period=10s \
  CMD curl -f http://localhost:8000/api/v1/ai/health || exit 1

CMD ["uvicorn", "ai_service.main:app", "--host", "0.0.0.0", "--port", "8000"]
