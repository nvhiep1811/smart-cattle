from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class Prediction(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True, allow_inf_nan=False)
    predicted_label: Literal['LSD', 'HEALTHY']
    confidence: float = Field(ge=0, le=100)
    model_version: str = Field(min_length=1, max_length=100, pattern=r'^\S(?:.*\S)?$')


class DiagnosisData(Prediction):
    disease_name: str
    description: str
    is_healthy: bool
    processing_time_ms: float = Field(ge=0)
    disclaimer: str


class DiagnosisResponse(BaseModel):
    code: Literal['SUCCESS'] = 'SUCCESS'
    message: str = 'Image assessment completed.'
    data: DiagnosisData


class ErrorResponse(BaseModel):
    code: str
    message: str
    data: None = None
