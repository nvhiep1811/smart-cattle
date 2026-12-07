"""Artifact-bound operational warning policy, not clinical calibration."""
import json
import logging
import math
import re
from dataclasses import dataclass
from pathlib import Path
from .schemas import Assessment, Prediction, QualityMetrics

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class AssessmentPolicy:
    policy_version: str
    model_sha256: str
    metadata_sha256: str
    manifest_sha256: str
    confidence_warning_threshold: float
    sharpness_min: float
    luminance_min: float
    luminance_max: float

    def __post_init__(self):
        if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,99}', self.policy_version):
            raise ValueError('Invalid policy version')
        if any(not re.fullmatch(r'[a-f0-9]{64}', v) for v in (self.model_sha256,self.metadata_sha256,self.manifest_sha256)):
            raise ValueError('Invalid policy identity')
        values=(self.confidence_warning_threshold,self.sharpness_min,self.luminance_min,self.luminance_max)
        if any(type(v) not in (int,float) or not math.isfinite(v) for v in values):
            raise ValueError('Invalid policy numbers')
        if not (0 <= self.confidence_warning_threshold <= 100 and 0 < self.sharpness_min <= 1040400
                and 0 <= self.luminance_min < self.luminance_max <= 255):
            raise ValueError('Degenerate assessment policy')


def _unique_object(pairs):
    result={}
    for key,value in pairs:
        if key in result: raise ValueError('Duplicate policy field')
        result[key]=value
    return result


def load_policy(path: Path, *, model_sha256: str, metadata_sha256: str) -> AssessmentPolicy | None:
    try:
        if not path.is_file(): return None
        if path.stat().st_size > 16384: raise ValueError('Oversized policy')
        value=json.loads(path.read_text(encoding='utf-8'),object_pairs_hook=_unique_object)
        fields={'schema_version','algorithm_version','policy_version','model_version','model_sha256',
                'metadata_sha256','manifest_sha256','confidence_warning_threshold','sharpness_min','luminance_min','luminance_max'}
        if (set(value) != fields or type(value['schema_version']) is not int or value['schema_version'] != 1
                or value['algorithm_version'] != 'uc10-assessment-v1'
                or not isinstance(value['model_version'],str) or not value['model_version'].strip()
                or value['model_sha256'] != model_sha256 or value['metadata_sha256'] != metadata_sha256):
            raise ValueError('Unsupported or mismatched policy')
        return AssessmentPolicy(**{key:value[key] for key in AssessmentPolicy.__dataclass_fields__})
    except (OSError,ValueError,TypeError,KeyError):
        logger.warning('ASSESSMENT_POLICY_UNAVAILABLE')
        return None


def assess(prediction: Prediction, metrics: QualityMetrics | None, policy: AssessmentPolicy | None) -> Assessment:
    reasons=[]
    available=policy is not None and metrics is not None
    if available and prediction.confidence < policy.confidence_warning_threshold: reasons.append('LOW_CONFIDENCE')
    if metrics is not None and metrics.short_edge_px < 224: reasons.append('LOW_RESOLUTION')
    if available:
        if metrics.sharpness_variance < policy.sharpness_min: reasons.append('BLUR_SUSPECTED')
        if metrics.mean_luminance < policy.luminance_min: reasons.append('UNDEREXPOSURE_SUSPECTED')
        if metrics.mean_luminance > policy.luminance_max: reasons.append('OVEREXPOSURE_SUSPECTED')
    else: reasons.append('POLICY_UNAVAILABLE')
    return Assessment(status='NEEDS_REVIEW' if reasons else 'NO_WARNING',reason_codes=reasons,
                      policy_version=policy.policy_version if available else None,
                      confidence_warning_threshold=policy.confidence_warning_threshold if available else None,
                      quality_metrics=metrics)
