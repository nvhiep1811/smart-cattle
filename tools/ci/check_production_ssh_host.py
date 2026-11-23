"""Require an IPv4 address from the Tailscale range before opening production SSH."""

from ipaddress import IPv4Address, IPv4Network
import os
import sys


def main():
    try:
        host = IPv4Address(os.environ.get("VPS_HOST", ""))
        if host in IPv4Network("100.64.0.0/10"):
            return
    except ValueError:
        pass
    sys.exit("VPS_HOST must be a Tailscale IPv4 address in 100.64.0.0/10")


if __name__ == "__main__":
    main()
