"""Host launcher only: one offline container executes all gateway audit fixtures.

Only cached Nginx and local OpenSSL are used; no Compose, .env, pulls or services.
OpenSSL generates disposable, dummy certificates, never application credentials.
"""

import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import uuid

ROOT = Path(__file__).resolve().parents[2]
IMAGE = "nginx:1.30.4-alpine3.24"
LABEL = "smartcattle.gateway-offline-audit"


def main():
    env = {k: v for k, v in os.environ.items() if k.upper() in {
        "PATH", "SYSTEMROOT", "WINDIR", "COMSPEC", "TEMP", "TMP", "USERPROFILE",
        "PROGRAMFILES", "PROGRAMDATA",
    }}
    env["MSYS_NO_PATHCONV"] = "1"

    def run(args, timeout=30, check=True):
        result = subprocess.run(args, env=env, capture_output=True, text=True, timeout=timeout)
        if check and result.returncode:
            raise RuntimeError(result.stdout + result.stderr)
        return result

    # Inspect before launch. Docker is never allowed to fetch a missing image.
    run(["docker", "image", "inspect", IMAGE])
    openssl = shutil.which("openssl", path=env.get("PATH"))
    if not openssl:
        git = shutil.which("git", path=env.get("PATH"))
        candidate = Path(git).parent.parent / "usr/bin/openssl.exe" if git else None
        if candidate and candidate.is_file():
            openssl = str(candidate)
    if not openssl:
        raise RuntimeError("Local OpenSSL is required for dummy TLS certificates; no download attempted")

    prefix = "sc-gateway-offline-" + uuid.uuid4().hex
    (ROOT / 'tmp').mkdir(exist_ok=True)
    # TemporaryDirectory removes only this uniquely owned dummy certificate directory.
    with tempfile.TemporaryDirectory(prefix=prefix + "-", dir=ROOT / "tmp") as directory:
        material = Path(directory)
        material.chmod(0o755)
        for name in ("cert", "untrusted"):
            run([openssl, "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-sha256",
                 "-days", "1", "-subj", "/CN=localhost",
                 "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1,DNS:127.0.0.1",
                 "-keyout", str(material / (name + "-key.pem")),
                 "-out", str(material / (name + ".pem"))], timeout=20)
        for pem in material.iterdir():
            pem.chmod(0o644)  # Public dummy test material, read by the non-root fixture.
        try:
            result = run([
                "docker", "run", "--rm", "--pull=never", "--name", prefix,
                "--label", f"{LABEL}={prefix}", "--network", "none", "--read-only",
                "--tmpfs", "/tmp:rw,noexec,nosuid,nodev,size=192m,mode=1777",
                "--cpus", "1", "--memory", "192m", "--memory-swap", "192m",
                "--pids-limit", "48", "--ulimit", "nofile=256:256",
                "--ulimit", "fsize=16777216:16777216", "--ulimit", "core=0:0",
                "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--user", "65534:65534", "--log-driver", "none",
                "--mount", f"type=bind,source={ROOT / 'infrastructure/nginx'},target=/source,readonly",
                "--mount", f"type=bind,source={material},target=/dummy-tls,readonly",
                "--entrypoint", "/usr/bin/env", IMAGE, "-i",
                "PATH=/usr/sbin:/usr/bin:/sbin:/bin", "HOME=/tmp", "LC_ALL=C",
                "/bin/sh", "-c",
                # Bound target-controlled output too, not just regular scratch files.
                'timeout 150 /bin/sh /source/tests/offline_security.sh > /tmp/audit.log 2>&1; '
                'result=$?; head -c 262144 /tmp/audit.log; exit "$result"',
            ], timeout=170, check=False)
            print(result.stdout, end="", flush=True)
            print(result.stderr, end="", flush=True)
            return result.returncode
        finally:
            # Covers timeout/interruption as well as normal --rm. Never touch shared containers.
            inspected = run(["docker", "container", "inspect", prefix], check=False)
            if inspected.returncode == 0:
                metadata = json.loads(inspected.stdout)[0]
                if metadata["Config"]["Labels"].get(LABEL) != prefix:
                    raise RuntimeError("Refusing cleanup without exact ownership label")
                run(["docker", "rm", "-f", prefix])
            elif "No such container" not in inspected.stderr and "No such object" not in inspected.stderr:
                raise RuntimeError("Could not verify owned-container cleanup: " + inspected.stderr)
            print("Cleaned owned offline fixture: " + prefix, flush=True)


if __name__ == "__main__":
    raise SystemExit(main())
