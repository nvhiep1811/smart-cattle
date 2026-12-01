"""Fail-closed validator for the two-farm production MCP boundary."""

import re
import sys
from pathlib import Path


FARM_ID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")


def valid_allowlist(path):
    try:
        content = Path(path).read_text(encoding="utf-8")
    except (OSError, UnicodeError):
        return False
    values = [line.partition("=")[2].strip() for line in content.splitlines()
              if line.startswith("APP_MCP_ACCESS_ALLOWED_FARMS=")]
    if len(values) != 1 or values[0].startswith(("'", '"')) or values[0].endswith(("'", '"')):
        return False
    farms = values[0].split(",")
    return len(farms) == 2 and len(set(farms)) == 2 and all(FARM_ID.fullmatch(farm) for farm in farms)


def main():
    if len(sys.argv) != 2 or not valid_allowlist(sys.argv[1]):
        print("Production MCP requires exactly two distinct lowercase farm UUIDs", file=sys.stderr)
        return 1
    print("Production MCP farm allowlist: exactly two distinct farm UUIDs")
    return 0


if __name__ == "__main__":
    sys.exit(main())
