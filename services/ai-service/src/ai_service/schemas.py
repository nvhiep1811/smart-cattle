from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator


class Prediction(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True, allow_inf_nan=False)
    predicted_label: Literal['LSD', 'HEALTHY']
    confidence: float = Field(ge=0, le=100)
    model_version: str = Field(min_length=1, max_length=100, pattern=r'^\S(?:.*\S)?$')


class QualityMetrics(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True, allow_inf_nan=False)
    short_edge_px: int = Field(ge=1)
    sharpness_variance: float = Field(ge=0, le=1040400)
    mean_luminance: float = Field(ge=0, le=255)


class Assessment(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True, allow_inf_nan=False)
    status: Literal['NO_WARNING', 'NEEDS_REVIEW']
    reason_codes: list[Literal['LOW_CONFIDENCE', 'LOW_RESOLUTION', 'BLUR_SUSPECTED',
        'UNDEREXPOSURE_SUSPECTED', 'OVEREXPOSURE_SUSPECTED', 'POLICY_UNAVAILABLE']]
    policy_version: str | None = Field(pattern=r'^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$')
    confidence_warning_threshold: float | None = Field(ge=0, le=100)
    quality_metrics: QualityMetrics | None

    @model_validator(mode='after')
    def consistent(self):
        order = ['LOW_CONFIDENCE', 'LOW_RESOLUTION', 'BLUR_SUSPECTED',
                 'UNDEREXPOSURE_SUSPECTED', 'OVEREXPOSURE_SUSPECTED', 'POLICY_UNAVAILABLE']
        if self.reason_codes != sorted(set(self.reason_codes), key=order.index):
            raise ValueError('Invalid assessment reason order')
        if (self.status == 'NO_WARNING') != (not self.reason_codes):
            raise ValueError('Invalid assessment status')
        if 'POLICY_UNAVAILABLE' in self.reason_codes:
            if self.policy_version is not None or self.confidence_warning_threshold is not None or any(
                    r not in ('POLICY_UNAVAILABLE', 'LOW_RESOLUTION') for r in self.reason_codes):
                raise ValueError('Invalid unavailable assessment')
        elif self.policy_version is None or self.confidence_warning_threshold is None or self.quality_metrics is None:
            raise ValueError('Incomplete assessed result')
        if ('LOW_RESOLUTION' in self.reason_codes) != (self.quality_metrics is not None and self.quality_metrics.short_edge_px < 224):
            raise ValueError('Invalid resolution assessment')
        return self


class BackendPrediction(Prediction):
    quality_metrics: QualityMetrics | None = None


class InputAssessment(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)
    status: Literal['ACCEPTED', 'NOT_CHECKED']
    gateModelVersion: str | None = Field(pattern=r'^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$')
    gatePolicyVersion: str | None = Field(pattern=r'^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$')

    @model_validator(mode='after')
    def consistent(self):
        if self.status == 'ACCEPTED':
            if self.gateModelVersion is None or self.gatePolicyVersion is None:
                raise ValueError('Accepted input requires scope versions')
        elif self.gateModelVersion is not None or self.gatePolicyVersion is not None:
            raise ValueError('Unchecked input cannot claim scope versions')
        return self


class ScreeningGuidance(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)
    policyVersion: Literal['screening-guidance-v1']
    reasonCodes: list[Literal['INPUT_SCOPE_NOT_VERIFIED', 'IMAGE_QUALITY_REVIEW',
        'RESULT_REQUIRES_REVIEW', 'SUSPECTED_LSD', 'OTHER_DISEASES_NOT_EXCLUDED']]
    recommendedActions: list[Literal['PROVIDE_CONTEXT_PHOTO', 'RETAKE_CLEAR_CLOSEUP', 'CONSULT_VETERINARIAN']]

    @model_validator(mode='after')
    def consistent(self):
        reasons = ['INPUT_SCOPE_NOT_VERIFIED', 'IMAGE_QUALITY_REVIEW', 'RESULT_REQUIRES_REVIEW',
                   'SUSPECTED_LSD', 'OTHER_DISEASES_NOT_EXCLUDED']
        actions = ['PROVIDE_CONTEXT_PHOTO', 'RETAKE_CLEAR_CLOSEUP', 'CONSULT_VETERINARIAN']
        if self.reasonCodes != sorted(set(self.reasonCodes), key=reasons.index):
            raise ValueError('Invalid guidance reason order')
        if self.recommendedActions != sorted(set(self.recommendedActions), key=actions.index):
            raise ValueError('Invalid guidance action order')
        if ('SUSPECTED_LSD' in self.reasonCodes) == ('OTHER_DISEASES_NOT_EXCLUDED' in self.reasonCodes):
            raise ValueError('Guidance must reflect one image label')
        expected = []
        if 'INPUT_SCOPE_NOT_VERIFIED' in self.reasonCodes:
            expected.append('PROVIDE_CONTEXT_PHOTO')
        if 'IMAGE_QUALITY_REVIEW' in self.reasonCodes:
            expected.append('RETAKE_CLEAR_CLOSEUP')
        if set(self.reasonCodes) & {'RESULT_REQUIRES_REVIEW', 'SUSPECTED_LSD'}:
            expected.append('CONSULT_VETERINARIAN')
        if self.recommendedActions != expected:
            raise ValueError('Guidance action/reason mismatch')
        return self


class DiagnosisData(Prediction):
    disease_name: str
    description: str
    is_healthy: bool
    processing_time_ms: float = Field(ge=0)
    disclaimer: str
    assessment: Assessment
    inputAssessment: InputAssessment
    screeningGuidance: ScreeningGuidance


class DiagnosisResponse(BaseModel):
    code: Literal['SUCCESS'] = 'SUCCESS'
    message: str = 'Image assessment completed.'
    data: DiagnosisData


class ErrorResponse(BaseModel):
    code: str
    message: str
    data: None = None
