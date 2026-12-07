"""Body admission must end even when an authenticated upload never completes."""

import asyncio
import json
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from vision_service.boundary import VisionBoundary
from vision_service.config import Settings


class BodyDeadlineTest(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.handled = 0

        async def downstream(scope, receive, send):
            self.handled += 1
            await receive()
            await send({'type': 'http.response.start', 'status': 204, 'headers': []})
            await send({'type': 'http.response.body', 'body': b''})

        self.downstream = downstream
        # Only transport settings are needed; no model, account or provider.
        self.settings = SimpleNamespace(service_token='dummy-local-token',
                                        max_request_bytes=32, max_inflight_requests=1,
                                        body_receive_timeout_seconds=0.05)
        self.boundary = VisionBoundary(downstream, self.settings)

    async def request(self, receive, *, app=None, method='POST', authenticated=True):
        output = []

        async def send(event):
            output.append(event)

        scope = {'type': 'http', 'method': method, 'path': '/api/v1/ai/diagnose',
                 'headers': [(b'x-service-token', b'dummy-local-token')] if authenticated else []}
        try:
            await asyncio.wait_for((app or self.boundary)(scope, receive, send), 0.5)
        except TimeoutError:
            self.fail('Incomplete body retained admission past its configured deadline')
        return output

    async def complete(self):
        return {'type': 'http.request', 'body': b'x', 'more_body': False}

    def status(self, output):
        return next(event['status'] for event in output if event['type'] == 'http.response.start')

    async def test_stalled_body_times_out_and_releases_admission(self):
        entered = asyncio.Event()

        async def stalled():
            entered.set()
            await asyncio.Event().wait()

        pending = asyncio.create_task(self.request(stalled))
        try:
            await asyncio.wait_for(entered.wait(), 0.5)
            self.assertEqual(self.status(await self.request(self.complete)), 503)
            output = await pending
            self.assertEqual(self.status(output), 408)
            payload = json.loads(next(event['body'] for event in output if event['type'] == 'http.response.body'))
            self.assertEqual(payload['code'], 'REQUEST_TIMEOUT')
            self.assertIsNone(payload['data'])
            self.assertEqual(self.handled, 0)
            self.assertEqual(self.status(await self.request(self.complete)), 204)
        finally:
            pending.cancel()
            await asyncio.gather(pending, return_exceptions=True)

    async def test_total_deadline_is_not_reset_by_small_chunks(self):
        async def trickling():
            await asyncio.sleep(0.015)
            return {'type': 'http.request', 'body': b'x', 'more_body': True}

        output = await self.request(trickling)
        self.assertEqual(self.status(output), 408)
        self.assertEqual(self.handled, 0)
        self.assertEqual(self.status(await self.request(self.complete)), 204)

    async def test_deadline_does_not_cancel_downstream_processing(self):
        async def slow_downstream(scope, receive, send):
            await asyncio.sleep(0.08)
            await self.downstream(scope, receive, send)

        app = VisionBoundary(slow_downstream, self.settings)
        self.assertEqual(self.status(await self.request(self.complete, app=app)), 204)

    async def test_disconnect_releases_admission_without_response(self):
        async def disconnected():
            return {'type': 'http.disconnect'}

        self.assertEqual(await self.request(disconnected), [])
        self.assertEqual(self.handled, 0)
        self.assertEqual(self.status(await self.request(self.complete)), 204)

    async def test_external_cancellation_propagates_and_releases_admission(self):
        entered = asyncio.Event()

        async def stalled():
            entered.set()
            await asyncio.Event().wait()

        pending = asyncio.create_task(self.request(stalled))
        try:
            await asyncio.wait_for(entered.wait(), 0.5)
            pending.cancel()
            with self.assertRaises(asyncio.CancelledError):
                await pending
            self.assertEqual(self.handled, 0)
            self.assertEqual(self.status(await self.request(self.complete)), 204)
        finally:
            pending.cancel()
            await asyncio.gather(pending, return_exceptions=True)

    async def test_unauthenticated_body_is_never_read(self):
        async def forbidden_receive():
            self.fail('Unauthenticated body must not be read')

        self.assertEqual(self.status(await self.request(forbidden_receive, authenticated=False)), 401)

    async def test_oversize_response_is_not_inside_receive_deadline(self):
        output = []

        async def oversized():
            return {'type': 'http.request', 'body': b'x' * 33, 'more_body': False}

        async def slow_send(event):
            if event['type'] == 'http.response.start':
                await asyncio.sleep(0.08)
            output.append(event)

        scope = {'type': 'http', 'method': 'POST',
                 'headers': [(b'x-service-token', b'dummy-local-token')]}
        await asyncio.wait_for(self.boundary(scope, oversized, slow_send), 0.5)
        starts = [event for event in output if event['type'] == 'http.response.start']
        self.assertEqual([event['status'] for event in starts], [413])
        self.assertEqual(self.handled, 0)
        self.assertEqual(self.status(await self.request(self.complete)), 204)


class BodyDeadlineSettingsTest(unittest.TestCase):
    def test_invalid_deadlines_fail_closed(self):
        for value in [0, -1, 121, float('nan'), float('inf'), float('-inf'), True, '10']:
            with self.subTest(value=value), self.assertRaises(ValueError):
                Settings(body_receive_timeout_seconds=value)

    def test_valid_deadline_is_loaded_from_environment(self):
        with patch.dict('os.environ', {'AI_BODY_RECEIVE_TIMEOUT_SECONDS': '2.5'}, clear=True):
            self.assertEqual(Settings.from_env().body_receive_timeout_seconds, 2.5)

    def test_invalid_environment_deadline_fails_closed(self):
        for value in ['nan', 'inf', '0', '-2', '121', 'oops', '']:
            with self.subTest(value=value), patch.dict('os.environ',
                    {'AI_BODY_RECEIVE_TIMEOUT_SECONDS': value}, clear=True), self.assertRaises(ValueError):
                Settings.from_env()


if __name__ == '__main__':
    unittest.main()
