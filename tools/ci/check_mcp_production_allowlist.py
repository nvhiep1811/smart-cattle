"""Fail-closed validator for the two-farm production MCP boundary."""

import re
import sys
from pathlib import Path


FARM_ID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
ALLOWLIST_ASSIGNMENT = re.compile(r"^\ufeff?\s*(?:export\s+)?APP_MCP_ACCESS_ALLOWED_FARMS\s*=")


def valid_allowlist(path):
    try:
        content = Path(path).read_text(encoding="utf-8")
    except (OSError, UnicodeError):
        return False
    assignments = [line for line in content.splitlines() if ALLOWLIST_ASSIGNMENT.match(line)]
    prefix = "APP_MCP_ACCESS_ALLOWED_FARMS="
    if len(assignments) != 1 or not assignments[0].startswith(prefix):
        return False
    value = assignments[0][len(prefix):]
    if value != value.strip() or value.startswith(("'", '"')) or value.endswith(("'", '"')):
        return False
    farms = value.split(",")
    return len(farms) == 2 and len(set(farms)) == 2 and all(FARM_ID.fullmatch(farm) for farm in farms)


def main():
    if len(sys.argv) != 2 or not valid_allowlist(sys.argv[1]):
        print("Production MCP requires exactly two distinct lowercase farm UUIDs", file=sys.stderr)
        return 1
    print("Production MCP farm allowlist: exactly two distinct farm UUIDs")
    return 0


if __name__ == "__main__":
    sys.exit(main())
