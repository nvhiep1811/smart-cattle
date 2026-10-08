"""Checksum-bound local scope gate; no training imports or network operations."""
import hashlib
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image

from .scope_gate import ScopeGatePolicy

MEAN = [0.485, 0.456, 0.406]
STD = [0.229, 0.224, 0.225]


def _unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('Duplicate scope metadata key')
        result[key] = value
    return result


def _invalid_constant(value):
    raise ValueError('Non-finite scope artifact constant')


def _json(path):
    with Path(path).open('rb') as stream:
        contents = stream.read(262145)
    if not contents or len(contents) > 262144:
        raise ValueError('Scope metadata/policy exceeds supported size')
    parsed = json.loads(contents, object_pairs_hook=_unique, parse_constant=_invalid_constant)
    if not isinstance(parsed, dict):
        raise ValueError('Scope metadata must be an object')
    return parsed, hashlib.sha256(contents).hexdigest()


class OnnxScopeGate:
    def __init__(self, session, policy, input_name, output_name):
        inputs, outputs = session.get_inputs(), session.get_outputs()
        if (len(inputs) != 1 or len(outputs) != 1
                or inputs[0].name != input_name or outputs[0].name != output_name
                or inputs[0].type != 'tensor(float)' or outputs[0].type != 'tensor(float)'
                or list(inputs[0].shape) != [1, 3, 224, 224] or list(outputs[0].shape) != [1, 2]):
            raise ValueError('Scope gate tensor contract mismatch')
        self.session, self.policy = session, policy
        self.model_version, self.policy_version = policy.model_version, policy.policy_version
        self.input_name, self.output_name = input_name, output_name

    @classmethod
    def from_files(cls, model, metadata, policy, threads=1):
        if type(threads) is not int or not 1 <= threads <= 16:
            raise ValueError('Scope thread limit invalid')
        meta, metadata_hash = _json(metadata)
        rules, _ = _json(policy)
        with Path(model).open('rb') as stream:
            model_hash = hashlib.file_digest(stream, 'sha256').hexdigest()
        required = {'schema_version', 'model_version', 'architecture', 'class_names', 'input_name',
                    'output_name', 'input_size', 'resize', 'mean', 'std', 'model_sha256'}
        optional = {'manifest_sha256', 'seed', 'pretrained', 'best_epoch'}
        if not required <= meta.keys() or not meta.keys() <= required | optional:
            raise ValueError('Unknown or missing scope metadata field')
        if (type(meta['schema_version']) is not int or meta['schema_version'] != 1
                or meta['class_names'] != ['OUT_OF_SCOPE', 'IN_SCOPE']
                or meta['architecture'] not in ('mobilenet_v3_small', 'efficientnet_b0')
                or meta['input_name'] != 'images' or meta['output_name'] != 'logits'
                or meta['input_size'] != [224, 224] or meta['resize'] != 'bilinear'
                or meta['mean'] != MEAN or meta['std'] != STD
                or meta['model_sha256'] != model_hash):
            raise ValueError('Scope preprocessing or model checksum mismatch')
        required_rules = {'schema_version', 'version', 'low', 'high', 'model_sha256', 'metadata_sha256'}
        if (not required_rules <= rules.keys()
                or not rules.keys() <= required_rules | {'selection_cohort', 'selection_report'}
                or type(rules['schema_version']) is not int or rules['schema_version'] != 1
                or rules['model_sha256'] != model_hash or rules['metadata_sha256'] != metadata_hash):
            raise ValueError('Scope policy checksum/schema mismatch')
        gate_policy = ScopeGatePolicy(rules['low'], rules['high'], meta['model_version'], rules['version'])
        options = ort.SessionOptions()
        options.intra_op_num_threads, options.inter_op_num_threads = threads, 1
        options.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
        session = ort.InferenceSession(str(model), sess_options=options, providers=['CPUExecutionProvider'])
        return cls(session, gate_policy, meta['input_name'], meta['output_name'])

    def predict(self, image):
        session = self.session
        if session is None or image.mode != 'RGB':
            raise ValueError('Scope gate is closed or image is not RGB')
        with image.resize((224, 224), Image.Resampling.BILINEAR) as resized:
            pixels = np.asarray(resized, dtype=np.float32) / 255.0
        tensor = np.ascontiguousarray(((pixels - np.asarray(MEAN, dtype=np.float32))
                                      / np.asarray(STD, dtype=np.float32)).transpose(2, 0, 1)[None, ...])
        outputs = session.run([self.output_name], {self.input_name: tensor})
        if len(outputs) != 1:
            raise ValueError('Invalid scope output count')
        logits = outputs[0]
        if (not isinstance(logits, np.ndarray) or logits.shape != (1, 2)
                or logits.dtype != np.float32 or not np.isfinite(logits).all()):
            raise ValueError('Invalid scope output')
        shifted = logits.astype(np.float64) - float(np.max(logits))
        probabilities = np.exp(shifted)
        probabilities /= probabilities.sum()
        score = float(probabilities[0, 1])
        self.policy.decide(score)  # Validate even if used through a different port consumer.
        return score

    def close(self):
        self.session = None


def create_scope_gate(settings):
    return OnnxScopeGate.from_files(settings.scope_gate_model_path, settings.scope_gate_metadata_path,
                                   settings.scope_gate_policy_path, settings.scope_gate_threads)
