import asyncio
import unittest

from fastapi import FastAPI
from fastapi.testclient import TestClient

from vision_service.application import create_app
from vision_service.config import Settings
from test_images import image_bytes


PATH = '/api/v1/ai/diagnose'
TOKEN = 'local-test-secret'


class BoundaryTest(unittest.TestCase):
    def setUp(self):
        self.client = TestClient(create_app(Settings(service_token=TOKEN)))
        self.headers = {'X-Service-Token': TOKEN}

    def test_unconfigured_auth_fails_closed(self):
        with TestClient(create_app(Settings(service_token=''))) as client:
            response = client.post(PATH, headers=self.headers)
        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.json()['code'], 'SERVICE_NOT_CONFIGURED')

    def test_missing_wrong_and_duplicate_tokens_rejected_before_body_validation(self):
        for headers in [{}, {'X-Service-Token': 'wrong'},
                        [('X-Service-Token', TOKEN), ('X-Service-Token', TOKEN)]]:
            response = self.client.post(PATH, headers=headers, content=b'bad multipart')
            self.assertEqual(response.status_code, 401)
            self.assertIsNone(response.json()['data'])
            self.assertNotIn(TOKEN, response.text)

    def test_valid_image_does_not_produce_fake_prediction(self):
        response = self.client.post(PATH, headers=self.headers,
                                    files={'file': ('skin.png', image_bytes(), 'image/png')})
        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.json()['code'], 'MODEL_NOT_READY')
        self.assertIsNone(response.json()['data'])

    def test_bad_image_uses_sanitized_error_envelope(self):
        response = self.client.post(PATH, headers=self.headers,
                                    files={'file': ('secret-name.png', b'bad', 'image/png')})
        self.assertEqual(response.status_code, 400)
        self.assertEqual(response.json()['code'], 'INVALID_IMAGE')
        self.assertNotIn('secret-name', response.text)

    def test_missing_file_uses_sanitized_validation_envelope(self):
        response = self.client.post(PATH, headers=self.headers)
        self.assertEqual(response.status_code, 422)
        self.assertEqual(response.json()['code'], 'INVALID_REQUEST')

    def test_extra_field_or_second_file_is_rejected(self):
        files = [('file', ('a.png', image_bytes(), 'image/png')),
                 ('file', ('b.png', image_bytes(), 'image/png'))]
        response = self.client.post(PATH, headers=self.headers, files=files)
        self.assertEqual(response.status_code, 422)
        response = self.client.post(PATH, headers=self.headers,
                                    files={'file': ('a.png', image_bytes(), 'image/png')},
                                    data={'image_url': 'https://example.test/image'})
        self.assertEqual(response.status_code, 422)

    def test_file_byte_limit_is_inclusive(self):
        content = image_bytes()
        for limit, expected in [(len(content), 503), (len(content) - 1, 413)]:
            with TestClient(create_app(Settings(service_token=TOKEN, max_file_bytes=limit))) as client:
                response = client.post(PATH, headers=self.headers,
                                       files={'file': ('a.png', content, 'image/png')})
                self.assertEqual(response.status_code, expected)

    def test_no_permissive_cors(self):
        response = self.client.options(PATH, headers={'Origin': 'https://example.test',
                                                      'Access-Control-Request-Method': 'POST'})
        self.assertNotIn('access-control-allow-origin', response.headers)

    def test_mounted_app_requires_auth_and_fails_closed_without_configuration(self):
        for configured, headers, code in [(TOKEN, {}, 'UNAUTHORIZED'),
                                           (TOKEN, {'X-Service-Token': 'wrong'}, 'UNAUTHORIZED'),
                                           ('', self.headers, 'SERVICE_NOT_CONFIGURED')]:
            parent = FastAPI()
            parent.mount('/vision', create_app(Settings(service_token=configured)))
            with TestClient(parent) as client:
                response = client.post('/vision' + PATH, headers=headers,
                                       files={'file': ('a.png', image_bytes(), 'image/png')})
            self.assertEqual(response.json()['code'], code)

    def test_openapi_describes_multipart_and_internal_token(self):
        schema = self.client.get('/openapi.json').json()
        operation = schema['paths'][PATH]['post']
        self.assertIn('multipart/form-data', operation['requestBody']['content'])
        self.assertTrue(operation['security'])
        self.assertEqual(schema['components']['securitySchemes']['ServiceToken']['name'], 'X-Service-Token')


class RequestLimitTest(unittest.IsolatedAsyncioTestCase):
    async def request(self, chunks, headers=None, *, mounted=False, token=TOKEN,
                      max_file_bytes=8, max_request_bytes=12, forbid_receive=False):
        settings = Settings(service_token=TOKEN, max_file_bytes=max_file_bytes, max_request_bytes=max_request_bytes)
        app = create_app(settings)
        if mounted:
            parent = FastAPI()
            parent.mount('/vision', app)
            app = parent
        events = iter([{'type': 'http.request', 'body': body, 'more_body': i < len(chunks) - 1}
                       for i, body in enumerate(chunks)])
        output = []

        async def receive():
            if forbid_receive:
                self.fail('Unauthenticated request body must never be read')
            return next(events, {'type': 'http.disconnect'})

        async def send(message):
            output.append(message)

        path = '/vision' + PATH if mounted else PATH
        scope = {'type': 'http', 'asgi': {'version': '3.0'}, 'http_version': '1.1',
                 'method': 'POST', 'scheme': 'http', 'path': path, 'raw_path': path.encode(),
                 'root_path': '', 'query_string': b'', 'server': ('test', 80), 'client': ('test', 1),
                 'headers': [(b'x-service-token', token.encode()), *(headers or [])]}
        await asyncio.wait_for(app(scope, receive, send), timeout=2)
        return next(event['status'] for event in output if event['type'] == 'http.response.start')

    async def test_no_content_length_still_limits_cumulative_chunks(self):
        self.assertEqual(await self.request([b'12345678', b'12345']), 413)

    async def test_declared_oversize_rejected_without_body(self):
        self.assertEqual(await self.request([], [(b'content-length', b'13')]), 413)

    async def test_underreported_length_cannot_bypass_limit(self):
        self.assertEqual(await self.request([b'12345678', b'12345'], [(b'content-length', b'1')]), 413)

    async def test_exact_request_limit_reaches_validation(self):
        self.assertEqual(await self.request([b'12345678', b'1234']), 422)

    async def test_invalid_content_length_rejected(self):
        self.assertEqual(await self.request([], [(b'content-length', b'not-a-number')]), 400)

    async def test_mounted_app_caps_chunked_request(self):
        self.assertEqual(await self.request([b'12345678', b'12345'], mounted=True), 413)

    async def test_unauthorized_body_is_not_read_with_or_without_mount(self):
        for mounted in [False, True]:
            self.assertEqual(await self.request([], mounted=mounted, token='wrong', forbid_receive=True), 401)

    async def test_real_multipart_at_limit_and_one_byte_over_in_chunks(self):
        content = image_bytes()
        body = (b'--bound\r\nContent-Disposition: form-data; name="file"; filename="a.png"\r\n'
                b'Content-Type: image/png\r\n\r\n' + content + b'\r\n--bound--\r\n')
        headers = [(b'content-type', b'multipart/form-data; boundary=bound')]
        for mounted in [False, True]:
            for payload, expected in [(body, 503), (body + b'x', 413)]:
                chunks = [payload[i:i+17] for i in range(0, len(payload), 17)]
                actual = await self.request(chunks, headers, mounted=mounted,
                                            max_file_bytes=len(content), max_request_bytes=len(body))
                self.assertEqual(actual, expected)
