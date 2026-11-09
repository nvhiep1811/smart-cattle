"""Real ONNX/Uvicorn smoke on a task-owned loopback port; always stop the child."""

import io
import json
import os
import socket
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, Request, build_opener

from PIL import Image


def request(base_url, path, *, data=None, headers=None, timeout=2):
    """Bounded loopback HTTP without proxy inheritance or test dependencies."""
    opener = build_opener(ProxyHandler({}))
    try:
        response = opener.open(Request(base_url + path, data=data, headers=headers or {}), timeout=timeout)
    except HTTPError as error:
        response = error
    with response:
        return response.status, response.read()


def wait_for_health(base_url, process, startup_timeout=30, request_timeout=2):
    deadline = time.monotonic() + startup_timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError('Uvicorn exited during startup')
        try:
            status, _ = request(base_url, '/health',
                                timeout=min(request_timeout, max(0.001, deadline - time.monotonic())))
            if status != 200:
                raise RuntimeError(f'Uvicorn health returned HTTP {status}')
            return
        except (URLError, TimeoutError):
            time.sleep(min(0.1, max(0, deadline - time.monotonic())))
    raise RuntimeError('Uvicorn startup deadline exceeded')


def main():
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0))
        port = listener.getsockname()[1]
    environment = dict(os.environ, AI_SERVICE_TOKEN='ci-smoke-only')
    base_url = f'http://127.0.0.1:{port}'
    process = subprocess.Popen(
        [sys.executable, '-m', 'uvicorn', 'ai_service.main:app',
         '--host', '127.0.0.1', '--port', str(port)], env=environment,
    )
    try:
        wait_for_health(base_url, process)
        assert request(base_url, '/api/v1/ai/health')[0] == 200
        status, body = request(base_url, '/api/v1/ai/ready')
        assert status == 200 and json.loads(body)['status'] == 'READY'
        assert request(base_url, '/api/v1/ai/diagnose', data=b'invalid')[0] == 401
        contents = io.BytesIO()
        with Image.new('RGB', (224, 224), color=(120, 120, 120)) as picture:
            picture.save(contents, format='PNG')
        boundary = 'smartcattle-ci-smoke-boundary'
        payload = (f'--{boundary}\r\n'
                   'Content-Disposition: form-data; name="file"; filename="skin.png"\r\n'
                   'Content-Type: image/png\r\n\r\n').encode() + contents.getvalue() + (
                   f'\r\n--{boundary}--\r\n').encode()
        status, body = request(base_url, '/api/v1/ai/diagnose', data=payload, headers={
            'X-Service-Token': 'ci-smoke-only',
            'Content-Type': f'multipart/form-data; boundary={boundary}',
        }, timeout=5)
        result = json.loads(body)
        assert status == 200 and result['code'] == 'SUCCESS'
        data = result['data']
        assert data['predicted_label'] in ('LSD', 'HEALTHY')
        assert 0 <= data['confidence'] <= 100
        assert data['is_healthy'] == (data['predicted_label'] == 'HEALTHY')
        status, body = request(base_url, '/openapi.json')
        assert status == 200
        paths = json.loads(body)['paths']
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
