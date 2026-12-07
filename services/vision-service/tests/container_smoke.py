"""Run explicitly inside the built image; exercise real Uvicorn over loopback."""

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


if __name__ == '__main__':
    environment = {key: value for key, value in os.environ.items() if not key.startswith('AI_')}
    environment['AI_SERVICE_TOKEN'] = 'container-smoke-only'
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0))
        port = listener.getsockname()[1]
    base_url = f'http://127.0.0.1:{port}'
    opener = build_opener(ProxyHandler({}))
    server = subprocess.Popen(
        [sys.executable, '-m', 'uvicorn', 'vision_service.main:app',
         '--host', '127.0.0.1', '--port', str(port)], env=environment,
    )
    try:
        deadline = time.monotonic() + 30
        while True:
            if server.poll() is not None or time.monotonic() >= deadline:
                raise RuntimeError('Uvicorn did not become live')
            try:
                with opener.open(base_url + '/health', timeout=2) as response:
                    assert response.status == 200
                break
            except (URLError, TimeoutError):
                time.sleep(0.1)
        with opener.open(base_url + '/api/v1/ai/health', timeout=2) as response:
            assert response.status == 200
        with opener.open(base_url + '/api/v1/ai/ready', timeout=2) as response:
            assert response.status == 200 and json.load(response)['status'] == 'READY'
        try:
            with opener.open(Request(base_url + '/api/v1/ai/diagnose', data=b'invalid'), timeout=2):
                raise AssertionError('Unauthenticated request was accepted')
        except HTTPError as denied:
            try:
                assert denied.code == 401
            finally:
                denied.close()
        contents = io.BytesIO()
        with Image.new('RGB', (224, 224), color=(120, 120, 120)) as picture:
            picture.save(contents, format='PNG')
        boundary = 'smartcattle-smoke-boundary'
        payload = (f'--{boundary}\r\n'
                   'Content-Disposition: form-data; name="file"; filename="skin.png"\r\n'
                   'Content-Type: image/png\r\n\r\n').encode() + contents.getvalue() + (
                   f'\r\n--{boundary}--\r\n').encode()
        request = Request(base_url + '/api/v1/ai/diagnose', data=payload, headers={
            'X-Service-Token': 'container-smoke-only',
            'Content-Type': f'multipart/form-data; boundary={boundary}',
        })
        with opener.open(request, timeout=5) as response:
            assert response.status == 200
            result = json.load(response)
        assert result['code'] == 'SUCCESS'
        assert result['data']['predicted_label'] in ('LSD', 'HEALTHY')
        assert 0 <= result['data']['confidence'] <= 100
        with opener.open(base_url + '/openapi.json', timeout=2) as response:
            paths = json.load(response)['paths']
        assert '/api/v1/ai/diagnose' in paths
        assert '/api/v1/ai/detect-cow' not in paths
        assert '/api/v1/ai/analyze-behavior' not in paths
        print('Container smoke PASS: health, readiness, auth, real multipart, no demo routes.')
    finally:
        server.terminate()
        try:
            server.wait(timeout=5)
        except subprocess.TimeoutExpired:
            server.kill()
            server.wait(timeout=5)
