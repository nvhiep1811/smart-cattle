"""Versioned advisory mapping; does not change disease labels, warnings or save policy."""
from .schemas import Assessment, InputAssessment, Prediction, ScreeningGuidance


def build_screening_guidance(prediction: Prediction, assessment: Assessment,
                             input_assessment: InputAssessment) -> ScreeningGuidance:
    reasons, actions = [], []
    if input_assessment.status == 'NOT_CHECKED':
        reasons.append('INPUT_SCOPE_NOT_VERIFIED')
        actions.append('PROVIDE_CONTEXT_PHOTO')
    if set(assessment.reason_codes) & {'LOW_RESOLUTION', 'BLUR_SUSPECTED',
                                     'UNDEREXPOSURE_SUSPECTED', 'OVEREXPOSURE_SUSPECTED'}:
        reasons.append('IMAGE_QUALITY_REVIEW')
        actions.append('RETAKE_CLEAR_CLOSEUP')
    if set(assessment.reason_codes) & {'LOW_CONFIDENCE', 'POLICY_UNAVAILABLE'}:
        reasons.append('RESULT_REQUIRES_REVIEW')
        actions.append('CONSULT_VETERINARIAN')
    if prediction.predicted_label == 'LSD':
        reasons.append('SUSPECTED_LSD')
        if 'CONSULT_VETERINARIAN' not in actions:
            actions.append('CONSULT_VETERINARIAN')
    else:
        reasons.append('OTHER_DISEASES_NOT_EXCLUDED')
    return ScreeningGuidance(policyVersion='screening-guidance-v1', reasonCodes=reasons,
                             recommendedActions=actions)
