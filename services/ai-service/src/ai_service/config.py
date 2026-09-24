"""Server-owned limits; never sourced from an inference request."""

import os
from dataclasses import dataclass, field


@dataclass(frozen=True)
class Settings:
    service_token: str = field(default='', repr=False)
    max_file_bytes: int = 10 * 1024 * 1024
    max_request_bytes: int = 11 * 1024 * 1024
    max_pixels: int = 20_000_000
    max_inflight_requests: int = 1

    def __post_init__(self):
        if min(self.max_file_bytes, self.max_request_bytes, self.max_pixels) <= 0:
            raise ValueError('Vision limits must be positive')
        if self.max_file_bytes > self.max_request_bytes:
            raise ValueError('File limit must not exceed request limit')
        if not 1 <= self.max_inflight_requests <= 16:
            raise ValueError('Concurrent request limit must be between 1 and 16')
        if self.service_token and (not self.service_token.isascii() or self.service_token.strip() != self.service_token):
            raise ValueError('Service token must be ASCII without surrounding whitespace')

    @classmethod
    def from_env(cls):
        return cls(
            service_token=os.getenv('AI_SERVICE_TOKEN', ''),
            max_file_bytes=int(os.getenv('AI_MAX_FILE_BYTES', str(10 * 1024 * 1024))),
            max_request_bytes=int(os.getenv('AI_MAX_REQUEST_BYTES', str(11 * 1024 * 1024))),
            max_pixels=int(os.getenv('AI_MAX_IMAGE_PIXELS', '20000000')),
            max_inflight_requests=int(os.getenv('AI_MAX_INFLIGHT_REQUESTS', '1')),
        )
