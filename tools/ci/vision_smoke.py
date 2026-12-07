"""Real ONNX/Uvicorn smoke on a task-owned loopback port; always stop the child."""

import argparse
import io
import json
import os
import socket
import subprocess
import sys
import time
from pathlib import Path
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


def check_runtime(environment, *, expected_model=None, enforce_scope=False):
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0))
        port = listener.getsockname()[1]
    base_url = f'http://127.0.0.1:{port}'
    process = subprocess.Popen(
        [sys.executable, '-m', 'uvicorn', 'vision_service.main:app',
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
        if enforce_scope:
            assert status == 422 and result['code'] in ('IMAGE_OUT_OF_SCOPE', 'IMAGE_SCOPE_UNCERTAIN'), result
            assert result['data'] is None
            return
        assert status == 200 and result['code'] == 'SUCCESS'
        data = result['data']
        if expected_model is not None:
            assert data['model_version'] == expected_model, data['model_version']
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release-config', action='store_true',
                        help='Check the packaged 1.1.0 classifier and runtime scope enforcement')
    args = parser.parse_args()
    environment = dict(os.environ, AI_SERVICE_TOKEN='ci-smoke-only')
    if not args.release_config:
        check_runtime(environment)
        return

    import vision_service

    models = Path(vision_service.__file__).resolve().parent / 'models'
    environment.update(
        AI_MODEL_PATH=str(models / 'smartcattle_skin_1.1.0.onnx'),
        AI_MODEL_METADATA_PATH=str(models / 'smartcattle_skin_1.1.0.json'),
        AI_INPUT_GATE_MODE='OFF',
    )
    # Use a synthetic out-of-scope image to test the classifier separately
    # without packaging cattle photos just to exercise the gate.
    check_runtime(environment, expected_model='1.1.0')
    environment.update(
        AI_INPUT_GATE_MODE='ENFORCE',
        AI_SCOPE_GATE_MODEL_PATH=str(models / 'scope-gate.onnx'),
        AI_SCOPE_GATE_METADATA_PATH=str(models / 'scope-gate.metadata.json'),
        AI_SCOPE_GATE_POLICY_PATH=str(models / 'scope-gate.policy.json'),
    )
    check_runtime(environment, enforce_scope=True)
    print('AI release smoke PASS: classifier 1.1.0 and enforced scope gate.')


if __name__ == '__main__':
    main()
