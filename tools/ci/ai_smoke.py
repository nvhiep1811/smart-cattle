"""Real ONNX/Uvicorn smoke on a task-owned loopback port; always stop the child."""

import io
import os
import socket
import subprocess
import sys
import time

import httpx
from PIL import Image


def wait_for_health(client, process, startup_timeout=30):
    deadline = time.monotonic() + startup_timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError('Uvicorn exited during startup')
        try:
            response = client.get('/health')
            response.raise_for_status()
            return
        except (httpx.ConnectError, httpx.TimeoutException):
            time.sleep(0.1)
    raise RuntimeError('Uvicorn startup deadline exceeded')


def main():
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0))
        port = listener.getsockname()[1]
    environment = dict(os.environ, AI_SERVICE_TOKEN='ci-smoke-only')
    process = subprocess.Popen(
        [sys.executable, '-m', 'uvicorn', 'ai_service.main:app',
         '--host', '127.0.0.1', '--port', str(port)], env=environment,
    )
    try:
        with httpx.Client(base_url=f'http://127.0.0.1:{port}', timeout=2, trust_env=False) as client:
            wait_for_health(client, process)
            assert client.get('/api/v1/ai/health').status_code == 200
            ready = client.get('/api/v1/ai/ready')
            assert ready.status_code == 200 and ready.json()['status'] == 'READY'
            assert client.post('/api/v1/ai/diagnose', content=b'invalid').status_code == 401
            contents = io.BytesIO()
            with Image.new('RGB', (224, 224), color=(120, 120, 120)) as picture:
                picture.save(contents, format='PNG')
            response = client.post(
                '/api/v1/ai/diagnose', headers={'X-Service-Token': 'ci-smoke-only'},
                files={'file': ('skin.png', contents.getvalue(), 'image/png')},
            )
            assert response.status_code == 200 and response.json()['code'] == 'SUCCESS'
            data = response.json()['data']
            assert data['predicted_label'] in ('LSD', 'HEALTHY')
            assert 0 <= data['confidence'] <= 100
            assert data['is_healthy'] == (data['predicted_label'] == 'HEALTHY')
            paths = client.get('/openapi.json').json()['paths']
            assert '/api/v1/ai/diagnose' in paths
            assert '/api/v1/ai/detect-cow' not in paths
            assert '/api/v1/ai/analyze-behavior' not in paths
            print('AI smoke PASS: real ONNX, readiness, auth, multipart, labels and OpenAPI.')
    finally:
        process.terminate()
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=5)


if __name__ == '__main__':
    main()
