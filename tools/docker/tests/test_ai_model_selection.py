"""Render real Compose configs with synthetic inputs; never contact the daemon."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[3]
DOCKER = shutil.which('docker')


@unittest.skipUnless(DOCKER, 'Docker CLI is required for Compose rendering checks')
class AiModelSelectionTest(unittest.TestCase):
    def render(self, compose, overrides=None, candidate=False):
        with tempfile.TemporaryDirectory() as directory:
            env = os.environ.copy()
            env['DOCKER_CONFIG'] = directory
            env.pop('AI_MODEL_PATH', None)
            env.pop('AI_MODEL_METADATA_PATH', None)
            # Supply every required Compose variable with synthetic input, never .env.
            text = (ROOT/compose).read_text(encoding='utf-8')
            env.update({key: 'compose-test-value' for key in re.findall(r'\$\{(\w+):\?', text)})
            env.update(overrides or {})
            args = [DOCKER, 'compose', '--env-file', str(ROOT/'.env.example'), '-f', str(ROOT/compose)]
            if candidate:
                args += ['-f', str(ROOT/'infrastructure/docker/docker-compose.ai-candidate.yml')]
            result = subprocess.run(args+['config', '--format', 'json'], cwd=ROOT,
                                    env=env, capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stderr)
            return json.loads(result.stdout)['services']['ai-service']['environment']

    def test_dev_and_prod_default_to_previous_model(self):
        for compose in ('infrastructure/docker/docker-compose.dev.yml',
                        'infrastructure/docker/docker-compose.prod.yml'):
            with self.subTest(compose=compose):
                env = self.render(compose)
                self.assertEqual(env.get('AI_MODEL_PATH'), '/app/src/ai_service/models/smartcattle_skin_1.0.0.onnx')
                self.assertEqual(env.get('AI_MODEL_METADATA_PATH'), '/app/src/ai_service/models/smartcattle_skin_1.0.0.json')

    def test_explicit_model_selection_reaches_container_environment(self):
        selection = {'AI_MODEL_PATH': '/app/src/ai_service/models/selected.onnx',
                     'AI_MODEL_METADATA_PATH': '/app/src/ai_service/models/selected.json'}
        for compose in ('infrastructure/docker/docker-compose.dev.yml',
                        'infrastructure/docker/docker-compose.prod.yml'):
            with self.subTest(compose=compose):
                env = self.render(compose, selection)
                self.assertEqual({key: env.get(key) for key in selection}, selection)

    def test_candidate_requires_opt_in_dev_override(self):
        env = self.render('infrastructure/docker/docker-compose.dev.yml', candidate=True)
        self.assertEqual(env.get('AI_MODEL_PATH'), '/app/src/ai_service/models/smartcattle_skin_1.1.0-candidate.onnx')
        self.assertEqual(env.get('AI_MODEL_METADATA_PATH'), '/app/src/ai_service/models/smartcattle_skin_1.1.0-candidate.json')


if __name__ == '__main__':
    unittest.main()
