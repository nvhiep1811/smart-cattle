"""Run explicitly inside the built image; exercise real Uvicorn over loopback."""

import io
import os
import subprocess
import sys
import time

import httpx
from PIL import Image


if __name__ == '__main__':
    environment = dict(os.environ, AI_SERVICE_TOKEN='container-smoke-only')
    server = subprocess.Popen(
        [sys.executable, '-m', 'uvicorn', 'ai_service.main:app',
         '--host', '127.0.0.1', '--port', '18000'], env=environment,
    )
    try:
        with httpx.Client(base_url='http://127.0.0.1:18000', timeout=2) as client:
            deadline = time.monotonic() + 15
            while True:
                try:
                    response = client.get('/health')
                    break
                except httpx.ConnectError:
                    if server.poll() is not None or time.monotonic() >= deadline:
                        raise RuntimeError('Uvicorn did not become live')
                    time.sleep(0.1)
            assert response.status_code == 200
            assert client.get('/api/v1/ai/health').status_code == 200
            ready = client.get('/api/v1/ai/ready')
            assert ready.status_code == 200 and ready.json()['status'] == 'READY'
            denied = client.post('/api/v1/ai/diagnose', content=b'invalid')
            assert denied.status_code == 401
            contents = io.BytesIO()
            picture = Image.new('RGB', (8, 8))
            try:
                picture.save(contents, format='PNG')
            finally:
                picture.close()
            result = client.post('/api/v1/ai/diagnose',
                                 headers={'X-Service-Token': 'container-smoke-only'},
                                 files={'file': ('skin.png', contents.getvalue(), 'image/png')})
            assert result.status_code == 200 and result.json()['code'] == 'SUCCESS'
            assert result.json()['data']['predicted_label'] in ('LSD', 'HEALTHY')
            paths = client.get('/openapi.json').json()['paths']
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
