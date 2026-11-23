"""Bounded quality proxies on the existing model crop; never changes its pixels."""
import numpy as np
from PIL import Image
from .schemas import QualityMetrics


def measure_quality(crop: Image.Image, short_edge_px: int) -> QualityMetrics:
    if crop.size != (224, 224):
        raise ValueError('Unsupported assessment crop')
    with crop.convert('L') as gray:
        values = np.asarray(gray, dtype=np.float64)
    laplacian = (values[:-2,1:-1] + values[2:,1:-1] + values[1:-1,:-2]
                 + values[1:-1,2:] - 4 * values[1:-1,1:-1])
    return QualityMetrics(short_edge_px=short_edge_px, sharpness_variance=float(np.var(laplacian)),
                          mean_luminance=float(np.mean(values)))
