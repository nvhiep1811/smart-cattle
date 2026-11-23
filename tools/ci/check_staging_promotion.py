"""Resolve the immutable artifact from the accepted staging attempt on main."""

import argparse
import re
import subprocess
import sys

from check_release_gate import read_api


def verify_staging_promotion(run, artifacts, repository, sha, run_id, workflow_id):
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise ValueError("Expected a full lowercase main SHA")
    repositories = (run.get("repository") or {}, run.get("head_repository") or {})
    if any((item.get("full_name") or "").lower() != repository.lower() for item in repositories):
        raise ValueError("Staging evidence is not from this repository")
    if (run.get("id"), run.get("workflow_id"), run.get("event"), run.get("head_branch"),
            run.get("head_sha"), run.get("status"), run.get("conclusion")) != (
                run_id, workflow_id, "workflow_dispatch", "main", sha, "completed", "success"):
        raise ValueError("Select a successful staging dispatch of this workflow for the exact main SHA")
    attempt = run.get("run_attempt")
    if type(attempt) is not int or attempt < 1:
        raise ValueError("Staging attempt is missing")
    expected = f"staging-verified-{sha}-{attempt}"
    matching = [item for item in artifacts if item.get("name") == expected]
    if len(matching) != 1 or matching[0].get("expired") is not False:
        raise ValueError("A unique, unexpired acceptance artifact from the successful attempt is required")
    artifact_id = matching[0].get("id")
    if type(artifact_id) is not int or artifact_id < 1:
        raise ValueError("Invalid acceptance artifact ID")
    return artifact_id


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository")
    parser.add_argument("sha")
    parser.add_argument("run_id")
    args = parser.parse_args()
    if not re.fullmatch(r"[1-9][0-9]{0,19}", args.run_id):
        parser.error("staging_run_id must be a positive GitHub Actions run ID")
    path = f"repos/{args.repository}/actions"
    try:
        workflow = read_api(f"{path}/workflows/cd.yml")
        run = read_api(f"{path}/runs/{args.run_id}")
        artifacts = read_api(f"{path}/runs/{args.run_id}/artifacts", "-F", "per_page=100")
        artifact_id = verify_staging_promotion(
            run, artifacts["artifacts"], args.repository, args.sha, int(args.run_id), workflow["id"])
    except (ValueError, KeyError, OSError, subprocess.SubprocessError) as error:
        sys.exit(f"Production promotion blocked: {error}")
    print(artifact_id)


if __name__ == "__main__":
    main()
