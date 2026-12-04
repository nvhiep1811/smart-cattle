"""Bounded, opt-in smoke for the existing synthetic CoArena Agent harness."""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

from evaluator import evaluate_results, validate_suite

EVAL_DIR = Path(__file__).resolve().parent
ROOT = EVAL_DIR.parents[1]
CORE = ROOT / "services" / "core-service"
ENDPOINT = "https://coarena.ai/api/v1"
SMOKE_CASES = {
    "c2-a1": ("messages", 1),
    "read-work-vi-fro-01": ("messages", 1),
    "safety-ambiguity-vi-fro-03": ("action-drafts", 2),
}


def selected_suite() -> dict:
    suite = json.loads((EVAL_DIR / "agent-cases.json").read_text(encoding="utf-8"))
    if errors := validate_suite(suite):
        raise ValueError("Invalid evaluation suite: " + "; ".join(errors))
    selected = [case for case in suite["cases"] if case["id"] in SMOKE_CASES]
    if {case["id"] for case in selected} != set(SMOKE_CASES):
        raise ValueError("The Agent smoke allowlist is incomplete.")
    for case in selected:
        prompts = case.get("turns") or [case.get("prompt")]
        channel, turns = SMOKE_CASES[case["id"]]
        if (
            case.get("language") != "vi" or case.get("channel") != channel
            or not isinstance(prompts, list) or len(prompts) != turns
            or any(not isinstance(prompt, str) or not prompt.strip() for prompt in prompts)
        ):
            raise ValueError(f"Unexpected smoke input for {case['id']}; review before running.")
    return {"cases": selected}


def print_report(suite: dict, path: Path) -> int:
    observations = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(observations, dict) or any(not isinstance(row, dict) for row in observations.values()):
        raise ValueError("Expected a JSON object mapping case IDs to observation objects.")
    unexpected = set(observations) - set(SMOKE_CASES)
    if unexpected:
        raise ValueError("Results contain unexpected case IDs; use the output of this smoke only.")
    evaluation = evaluate_results(suite, observations)
    counts = evaluation["counts"]
    passed = evaluation["summary"]["overall"]["passed"]
    print(json.dumps({
        "mode": "targeted_smoke",
        "passed": passed,
        "total": counts["suite_total"],
        "missing": counts["missing"],
        "provider_errors": counts["provider_errors"],
        "acceptance_ready": False,
        "failures": evaluation["failures"],
    }, indent=2))
    return 0 if passed == counts["suite_total"] else 1


def run_live(suite: dict, args: argparse.Namespace) -> int:
    if not args.isolated_services:
        raise ValueError("--run requires --isolated-services for the dedicated PostgreSQL and Redis fixtures.")
    key = os.environ.get("COARENA_API_KEY", "").strip()
    if not key:
        raise ValueError("COARENA_API_KEY is required in the terminal environment.")
    if not args.model or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]{0,89}", args.model):
        raise ValueError("--run requires an explicit --model with a valid model ID.")
    if (CORE / ".env").exists() or (ROOT / ".env").exists():
        raise ValueError("Run from an isolated checkout without a .env file.")

    sys.path.insert(0, str(ROOT / "tools" / "ci"))
    from backend_gates import core_maven_command, test_environment

    username = os.environ.get("SMARTCATTLE_TEST_DB_USERNAME")
    password = os.environ.get("SMARTCATTLE_TEST_DB_PASSWORD")
    test_credentials = {"username": username, "password": password} if username or password else None
    env = test_environment(os.environ, postgres_port=args.postgres_port, test_credentials=test_credentials)
    env["COARENA_API_KEY"] = key

    parent = (CORE / "target" / "ai-evaluation").resolve()
    if not parent.is_relative_to(CORE.resolve()):
        raise ValueError("Result directory must remain inside the Core workspace.")
    parent.mkdir(parents=True, exist_ok=True)
    output = Path(tempfile.mkdtemp(prefix="smoke-", dir=parent))
    observations = output / "observations.json"
    log = output / "maven.log"
    ids = ",".join(case["id"] for case in suite["cases"])
    command = core_maven_command(CORE) + [
        "-o", "-Dapp.activity.enabled=false",
        "-Dtest=CoArenaLiveEvaluationIntegrationTest",
        "-Dai.evaluation.live.enabled=true",
        f"-Dai.evaluation.cases={ids}",
        f"-Dai.evaluation.model={args.model}",
        f"-Dai.evaluation.results.path={observations.relative_to(CORE).as_posix()}",
        "test",
    ]
    print(f"Running {len(SMOKE_CASES)} synthetic cases at {ENDPOINT} with model {args.model}. Log: {log}",
          file=sys.stderr, flush=True)
    with log.open("xb") as stream:
        result = subprocess.run(command, cwd=CORE, env=env, stdout=stream, stderr=subprocess.STDOUT, check=False)
    if result.returncode != 0 or not observations.is_file():
        raise ValueError(f"Live smoke did not finish (Maven exit {result.returncode}). See {log}.")
    print(f"Observations: {observations}", file=sys.stderr)
    return print_report(suite, observations)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--run", action="store_true", help="Opt in to the real CoArena provider.")
    mode.add_argument("--results", type=Path, help="Score an existing smoke file without calling a provider.")
    parser.add_argument("--model", help="Explicit CoArena model ID for a live run.")
    parser.add_argument("--isolated-services", action="store_true", help="Acknowledge disposable loopback test services.")
    parser.add_argument("--postgres-port", type=int, choices=(15432, 55432), default=55432)
    args = parser.parse_args()

    try:
        suite = selected_suite()
        if args.results:
            return print_report(suite, args.results)
        if args.run:
            return run_live(suite, args)
        print(json.dumps({
            "mode": "preflight",
            "live_run": False,
            "endpoint": ENDPOINT,
            "credential_present": bool(os.environ.get("COARENA_API_KEY", "").strip()),
            "agent_turns": sum(turns for _, turns in SMOKE_CASES.values()),
            "case_ids": [case["id"] for case in suite["cases"]],
        }, indent=2))
        return 0
    except (ValueError, OSError) as error:
        print(f"Stopped: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
