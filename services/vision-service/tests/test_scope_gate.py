import importlib
import unittest

try:
    gate = importlib.import_module('vision_service.scope_gate')
except ModuleNotFoundError:
    gate = None


class ScopeGateDecisionTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(gate, 'Gate decision policy not implemented')

    def test_boundary_scores_are_not_swapped(self):
        policy = gate.ScopeGatePolicy(0.2, 0.8, 'fixture-model', 'fixture-policy')
        for score, expected in ((0, 'OUT_OF_SCOPE'), (0.2, 'OUT_OF_SCOPE'),
                                (0.5, 'UNCERTAIN'), (0.8, 'ACCEPTED'), (1, 'ACCEPTED')):
            self.assertEqual(policy.decide(score).value, expected)

    def test_nonfinite_boolean_or_outside_unit_interval_never_becomes_healthy(self):
        policy = gate.ScopeGatePolicy(0.2, 0.8, 'fixture-model', 'fixture-policy')
        for value in (float('nan'), float('inf'), -1, 2, True, '0.9'):
            with self.subTest(value=value), self.assertRaises(ValueError):
                policy.decide(value)

    def test_invalid_policy_or_version_is_rejected(self):
        for low, high, model, policy in ((0.8, 0.2, 'v1', 'p1'), (0.2, 0.2, 'v1', 'p1'),
                                       (0.2, 0.8, '', 'p1'), (0.2, 0.8, 'v1', ' p1'),
                                       (-0.1, 0.8, 'v1', 'p1'), (0.2, 0.8, 'v1', 'p' * 101)):
            with self.subTest(low=low, model=model), self.assertRaises(ValueError):
                gate.ScopeGatePolicy(low, high, model, policy)


if __name__ == '__main__':
    unittest.main()
