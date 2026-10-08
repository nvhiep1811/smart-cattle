"""Model-independent, tri-state scope policy; not a disease classifier."""
from dataclasses import dataclass
from enum import StrEnum
import math
from numbers import Real
import re
from typing import Protocol

from PIL import Image


class ScopeDecision(StrEnum):
    ACCEPTED = 'ACCEPTED'
    OUT_OF_SCOPE = 'OUT_OF_SCOPE'
    UNCERTAIN = 'UNCERTAIN'


def unit_score(value):
    if isinstance(value, bool) or not isinstance(value, Real) or not math.isfinite(value) or not 0 <= value <= 1:
        raise ValueError('Scope score must be finite within [0,1]')
    return float(value)


@dataclass(frozen=True)
class ScopeGatePolicy:
    low: float
    high: float
    model_version: str
    policy_version: str

    def __post_init__(self):
        if unit_score(self.low) >= unit_score(self.high):
            raise ValueError('Invalid scope threshold order')
        for version in (self.model_version, self.policy_version):
            if not isinstance(version, str) or not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,99}', version):
                raise ValueError('Invalid scope version')

    def decide(self, score):
        score = unit_score(score)
        if score >= self.high:
            return ScopeDecision.ACCEPTED
        if score <= self.low:
            return ScopeDecision.OUT_OF_SCOPE
        return ScopeDecision.UNCERTAIN


class ScopeGateBackend(Protocol):
    policy: ScopeGatePolicy
    model_version: str
    policy_version: str

    def predict(self, image: Image.Image) -> float: ...
    def close(self) -> None: ...
