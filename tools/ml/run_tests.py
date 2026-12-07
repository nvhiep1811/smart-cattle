"""Run offline ML tooling tests from any working directory, without training."""
from pathlib import Path
import sys
import tempfile
import unittest


if __name__ == '__main__':
    ml_root = Path(__file__).resolve().parent
    repo_root = ml_root.parents[1]
    sys.path[:0] = [str(ml_root), str(repo_root / 'services/vision-service/src')]
    # Some Windows sandbox sessions cannot write the user's default temp root.
    with tempfile.TemporaryDirectory(prefix='ml-tests-', dir=ml_root) as test_temp:
        tempfile.tempdir = test_temp
        suite = unittest.defaultTestLoader.discover(str(ml_root / 'tests'))
        result = unittest.TextTestRunner(verbosity=2).run(suite)
    sys.exit(0 if result.wasSuccessful() else 1)
