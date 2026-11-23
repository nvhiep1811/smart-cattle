"""Authenticate before multipart parsing and bound the actual ASGI body."""

import asyncio
import secrets
from threading import BoundedSemaphore

from .config import Settings
from .errors import VisionError, error_response


class VisionBoundary:
    def __init__(self, app, settings: Settings):
        self.app = app
        self.settings = settings
        self.slots = BoundedSemaphore(settings.max_inflight_requests)

    async def __call__(self, scope, receive, send):
        # Every POST in this internal sub-application is protected, regardless
        # of mount/root_path. Routing must never determine whether auth applies.
        protected = scope['type'] == 'http' and scope['method'] == 'POST'
        if not protected:
            await self.app(scope, receive, send)
            return

        async def reject(status, code, message):
            await error_response(status, code, message)(scope, receive, send)

        if not self.settings.service_token:
            await reject(503, 'SERVICE_NOT_CONFIGURED', 'Inference service is not configured.')
            return
        tokens = [v for k, v in scope['headers'] if k.lower() == b'x-service-token']
        if len(tokens) != 1 or not secrets.compare_digest(tokens[0], self.settings.service_token.encode('ascii')):
            await reject(401, 'UNAUTHORIZED', 'Valid service authentication is required.')
            return
        if not self.slots.acquire(blocking=False):
            await reject(503, 'SERVICE_BUSY', 'Image service is busy; retry later.')
            return
        try:
            await self.read_bounded(scope, receive, send, reject)
        finally:
            self.slots.release()

    async def read_bounded(self, scope, receive, send, reject):
        lengths = [v for k, v in scope['headers'] if k.lower() == b'content-length']
        if lengths:
            if len(lengths) != 1 or not lengths[0].isdigit():
                await reject(400, 'INVALID_REQUEST', 'Invalid request length.')
                return
            # Avoid parsing an arbitrarily long integer supplied by the caller.
            normalized = lengths[0].lstrip(b'0') or b'0'
            limit = str(self.settings.max_request_bytes).encode()
            if len(normalized) > len(limit) or (len(normalized) == len(limit) and normalized > limit):
                await reject(413, 'REQUEST_TOO_LARGE', 'Request exceeds the byte limit.')
                return

        body = bytearray()
        try:
            # A total deadline, not a per-chunk idle timeout. Do not include
            # downstream multipart processing or inference in this budget.
            async with asyncio.timeout(self.settings.body_receive_timeout_seconds):
                while True:
                    event = await receive()
                    if event['type'] == 'http.disconnect':
                        return
                    chunk = event.get('body', b'')
                    if len(body) + len(chunk) > self.settings.max_request_bytes:
                        raise VisionError(413, 'REQUEST_TOO_LARGE', 'Request exceeds the byte limit.')
                    body.extend(chunk)
                    if not event.get('more_body', False):
                        break
        except TimeoutError:
            await reject(408, 'REQUEST_TIMEOUT', 'Request body was not received in time.')
            return
        except VisionError as exc:
            await reject(exc.status, exc.code, exc.message)
            return

        delivered = False

        async def replay():
            nonlocal delivered
            if not delivered:
                delivered = True
                return {'type': 'http.request', 'body': bytes(body), 'more_body': False}
            return await receive()

        await self.app(scope, replay, send)
