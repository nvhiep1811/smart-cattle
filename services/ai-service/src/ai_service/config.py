"""Server-owned limits; never sourced from an inference request."""

import math
import os
from dataclasses import dataclass, field


@dataclass(frozen=True)
class Settings:
    service_token: str = field(default='', repr=False)
    max_file_bytes: int = 10 * 1024 * 1024
    max_request_bytes: int = 11 * 1024 * 1024
    max_pixels: int = 20_000_000
    max_inflight_requests: int = 1
    input_gate_mode: str = 'OFF'
    scope_gate_model_path: str = field(default='', repr=False)
    scope_gate_metadata_path: str = field(default='', repr=False)
    scope_gate_policy_path: str = field(default='', repr=False)
    scope_gate_threads: int = 1
    body_receive_timeout_seconds: float = 10.0

    def __post_init__(self):
        if min(self.max_file_bytes, self.max_request_bytes, self.max_pixels) <= 0:
            raise ValueError('Vision limits must be positive')
        if self.max_file_bytes > self.max_request_bytes:
            raise ValueError('File limit must not exceed request limit')
        if not 1 <= self.max_inflight_requests <= 16:
            raise ValueError('Concurrent request limit must be between 1 and 16')
        if self.service_token and (not self.service_token.isascii() or self.service_token.strip() != self.service_token):
            raise ValueError('Service token must be ASCII without surrounding whitespace')
        if self.input_gate_mode not in {'OFF', 'ENFORCE'}:
            raise ValueError('Unknown input gate mode')
        if type(self.scope_gate_threads) is not int or not 1 <= self.scope_gate_threads <= 16:
            raise ValueError('Invalid scope gate thread limit')
        if (type(self.body_receive_timeout_seconds) not in (int, float)
                or not math.isfinite(self.body_receive_timeout_seconds)
                or not 0 < self.body_receive_timeout_seconds <= 120):
            raise ValueError('Body receive timeout must be finite and between 0 and 120 seconds (exclusive of 0)')

    @classmethod
    def from_env(cls):
        return cls(
            service_token=os.getenv('AI_SERVICE_TOKEN', ''),
            max_file_bytes=int(os.getenv('AI_MAX_FILE_BYTES', str(10 * 1024 * 1024))),
            max_request_bytes=int(os.getenv('AI_MAX_REQUEST_BYTES', str(11 * 1024 * 1024))),
            max_pixels=int(os.getenv('AI_MAX_IMAGE_PIXELS', '20000000')),
            max_inflight_requests=int(os.getenv('AI_MAX_INFLIGHT_REQUESTS', '1')),
            input_gate_mode=os.getenv('AI_INPUT_GATE_MODE', 'OFF'),
            scope_gate_model_path=os.getenv('AI_SCOPE_GATE_MODEL_PATH', ''),
            scope_gate_metadata_path=os.getenv('AI_SCOPE_GATE_METADATA_PATH', ''),
            scope_gate_policy_path=os.getenv('AI_SCOPE_GATE_POLICY_PATH', ''),
            scope_gate_threads=int(os.getenv('AI_SCOPE_GATE_THREADS', '1')),
            body_receive_timeout_seconds=float(os.getenv('AI_BODY_RECEIVE_TIMEOUT_SECONDS', '10')),
        )
