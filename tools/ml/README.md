# ML tooling tests

Audit, curated split, scope-policy and notebook-packaging tests run offline.
Use a separate environment; do not add these research dependencies to the
vision-service Docker image or its runtime dependency manifest.

From the repository root, in PowerShell:

```powershell
uv venv tools/ml/.venv --python 3.12
uv pip install --link-mode copy --python tools/ml/.venv/Scripts/python.exe -r tools/ml/requirements-test.txt
& tools/ml/.venv/Scripts/python.exe tools/ml/run_tests.py
if ($LASTEXITCODE -ne 0) { throw 'ML tooling tests failed.' }
```

`run_tests.py` configures the tooling and vision-service source import paths,
uses a temporary fixture directory inside the workspace, removes it on exit,
and returns a nonzero status when any test fails. Tests do not train models,
download pretrained weights, or contact image providers. The numerical
BatchNorm test is skipped when Torch is absent; run it in a prepared training
environment to exercise real gradients. Do not install Torch just to suppress
that explicit skip in the lightweight audit environment.

Windows publication uses `os.rename` (no replacement on Windows), while POSIX
retains hardlink publication. Existing destination files, including files
created by a concurrent writer, must never be overwritten. See the
[Python rename contract](https://docs.python.org/3/library/os.html#os.rename).

Historical notebook guard regressions use version-specific fixtures rather
than inheriting the moving current template. V4 packaging constructs its own
manifest-bound approval guard and cannot inherit V5 approval permissions.

Passing this suite verifies tooling contracts, not model accuracy or acceptance.
It does not replace `services/vision-service/tests`, Colab training/export parity,
or the scope dataset's coverage and approval requirements.

## Phạm vi bàn giao

Các helper/test phục vụ audit, packaging và training protocol. Helper phiên bản
cũ và `tests/fixtures` vẫn cần cho regression/builder, không phải danh sách
model được duyệt deploy. Fixture là test source, không có ảnh hoặc trọng số.

Xem [AI hiện hành](../../docs/ai/README.md) và
[bàn giao artifact](../../docs/ai/model-artifact-handoff.md). Dataset, ZIP train
và trọng số scope phân phối riêng; không train lại chỉ vì pull repo.

## Historical verification — 2026-10-08

- Full ML tooling suite: 243 tests, no failures/errors, one explicit skip
  (`test_real_bn_running_stats_stay_fixed_but_affine_gradients_remain`, requires Torch).
- Separate vision-service runtime suite: 83 tests, no failures/errors/skips.
  The sandbox run stopped progressing and was terminated; a bounded rerun outside
  that sandbox completed in 3.182 seconds. The upstream TestClient deprecation
  warning remains; it is not a test failure.
- The V3 guard fixture exactly matches the archived V3 cell.
- The generated V4 code cells compile and reject foreign approval versions,
  missing permissions and a manifest changed after packaging.
- Published V9 ZIP SHA256 stays
  `9a989a42c96dffacc1dd2d7c7029fabf2138bd4f3afeb37b212fc3aec9ae2e16`.
  This fix does not require another dataset upload or retraining.

All temporary test sessions were completed or stopped. No training, external
provider calls, production dependency edits or model acceptance were performed.
