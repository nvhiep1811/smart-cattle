"""Offline Expo Go component snapshots. See README.md for prerequisites."""
import argparse
import io
from contextlib import ExitStack
from http.client import HTTPException
from itertools import groupby
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.request import urlopen
from xml.etree import ElementTree

from PIL import Image, ImageChops
from badge_geometry import validate_badges

ROOT = Path(__file__).resolve().parent
ACTUAL = ROOT / "actual"
BASE = ROOT / "baselines"
PAGES = {"vi": "#aa00ff", "en": "#0055ff", "vi-scan": "#ff0088", "en-scan": "#ff5500",
         "vi-help": "#ee1100", "en-help": "#11aa33"}
EXPO = "host.exp.exponent"


def adb(*args, binary=False):
    out = subprocess.check_output(["adb", "-s", "emulator-5554", *args], timeout=20)
    return out if binary else out.decode().strip()


def shell(*args):
    return adb("shell", *args)


def launch(stack):
    message = "Start the visual Metro server first (127.0.0.1:18981)"
    try:
        with urlopen("http://127.0.0.1:18981/status", timeout=5) as response:
            status = response.read(129)
    except (OSError, HTTPException) as error:
        raise RuntimeError(message) from error
    if len(status) > 128 or status.strip() != b"packager-status:running":
        raise RuntimeError(message)
    port = "tcp:18981"
    for line in adb("reverse", "--list").splitlines():
        fields = line.split()
        if len(fields) >= 2 and fields[-2] == port:
            if fields[-1] != port:
                raise RuntimeError(f"ADB reverse {port} already points to another service")
            return  # The caller owns this mapping; leave it in place.
    adb("reverse", "--no-rebind", port, port)
    stack.callback(adb, "reverse", "--remove", port)


def frame(page=None, timeout=90):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        image = Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", binary=True))).convert("RGB")
        # Markers are solid 4 dp bars. Ignore isolated pixels and unrelated UI.
        markers = {tuple(bytes.fromhex(value[1:])) for name, value in PAGES.items()
                   if page is None or name == page}
        first = start = None
        colors = (image.getpixel((10, y)) for y in range(image.height))
        y = 0
        for color, run in groupby(colors):
            top = y
            y += sum(1 for _ in run)
            if y - top < 4 or image.getpixel((image.width // 2, top)) != color:
                continue
            if color in markers:
                first, start = top, y
            elif color == (0, 204, 255) and start is not None and top > start:
                return image, first, start, top
        time.sleep(0.4)
    raise RuntimeError(f"Missing fixture markers ({page}); inspect Expo Go for overlays or overflow")


def expo_nodes():
    raw = adb("exec-out", "uiautomator", "dump", "/dev/tty", binary=True)
    # UI Automator writes its own status line after the XML. Keep the dump in memory.
    start = raw.find(b"<?xml")
    xml, end, _ = raw.partition(b"</hierarchy>")
    if start < 0 or not end:
        raise RuntimeError("Could not read Android accessibility hierarchy")
    root = ElementTree.fromstring(xml[start:] + end)
    return [node for node in root.iter("node") if node.get("package") == EXPO]


def tab_center(page):
    matches = [node for node in expo_nodes() if node.get("content-desc") == page
               and node.get("clickable") == "true" and node.get("enabled") == "true"]
    if len(matches) != 1:
        raise RuntimeError(f"Expected one enabled fixture tab: {page}, found {len(matches)}")
    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", matches[0].get("bounds", ""))
    if bounds:
        left, top, right, bottom = map(int, bounds.groups())
        if left < right and top < bottom:
            return (left + right) // 2, (top + bottom) // 2
    raise RuntimeError(f"Invalid fixture tab bounds: {page}")


def scan_cards_visible(image):
    """Three dark cards separated by white gaps. Markers alone only confirm layout."""
    rows = ImageChops.difference(image, Image.new("RGB", image.size, "white")).getprojection()[1]
    return sum(1 for painted, _ in groupby(rows) if painted) == 3


def capture(page, width, scale):
    image, _, _, _ = frame()
    if image.width != width:
        raise RuntimeError(f"Expected {width}px, got {image.width}px")
    # A newly mounted Expo view can ignore the first touch during startup.
    for attempt in range(3):
        try:
            if attempt:
                frame(timeout=5)  # Never tap outside the fixture.
            x, y = tab_center(page)
            shell("input", "tap", str(x), str(y))
            time.sleep(1)
            image, top, start, end = frame(page, timeout=8)
            break
        except RuntimeError:
            if attempt == 2:
                raise
    if image.width != width or image.getpixel((width - 10, top + 3)) != (23, round(scale * 100), 211):
        raise RuntimeError("Unexpected display settings")
    # Only the component area is recorded; exclude Android chrome, development controls and clock.
    crop = image.crop((0, start, width, end))
    for _ in range(5):
        other, _, a, b = frame(page, timeout=5)
        updated = other.crop((0, a, width, b))
        if updated.size == crop.size and not ImageChops.difference(crop, updated).getbbox():
            if page.endswith("-scan") and not scan_cards_visible(updated):
                time.sleep(0.4)
                continue
            return crop
        crop = updated
    if page.endswith("-scan") and not scan_cards_visible(crop):
        raise RuntimeError(f"Missing Vision card(s): {page}")
    raise RuntimeError(f"Unstable snapshot: {page}")


def compare(image, name, record):
    image.save(ACTUAL / name)
    if not name.endswith("-scan.png"):
        try:
            validate_badges(image, name.endswith("-help.png"))
        except ValueError as error:
            print(name, error, file=sys.stderr, flush=True)
            return False
    expected = BASE / name
    if record:
        image.save(expected)
        return True
    if not expected.exists():
        return False
    with Image.open(expected) as baseline:
        if image.size != baseline.size:
            return False
        diff = ImageChops.difference(image, baseline)
        if diff.getbbox():
            diff.save(ACTUAL / ("diff-" + name))
            return False
    return True


def check_labels(page):
    """Check what Android exposes to accessibility services, not just the catalog."""
    expected = {
        "vi-help": (
            "Chờ gửi, 109 việc", "Thông báo, 33 chưa đọc", "Tất cả, 240 phiếu",
            "Đang xử lý, 120 phiếu", "Cần xác nhận, 120 phiếu", "Hỗ trợ, 12 phiếu cần xác nhận",
        ),
        "en-help": (
            "Pending sync: 109", "Notifications, unread: 33", "All, Tickets: 240",
            "In progress, Tickets: 120", "To confirm, Tickets: 120", "Support, awaiting your confirmation: 12",
        ),
    }[page]
    labels = [node.get("content-desc", "") for node in expo_nodes()]
    invalid = [label for label in expected if labels.count(label) != 1]
    if invalid or any("99+" in label for label in labels):
        raise RuntimeError(f"{page}: missing, duplicate or capped accessibility counts: {invalid}")
    print(page, "accessibility labels PASS", len(expected), flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--record", nargs="?", const="all", action="append", choices=["all", "actions", "scan", "help"],
                        help="Replace only the specified group of baselines; compare the rest")
    parser.add_argument("--quick", action="store_true")
    parser.add_argument("--only", choices=["actions", "scan", "help"],
                        help="Capture just one group across the selected configurations")
    args = parser.parse_args()
    if adb("emu", "avd", "name").splitlines()[0] != "SmartCattle-Test":
        raise RuntimeError("Expected SmartCattle-Test on emulator-5554")
    if shell("wm", "density") != "Physical density: 420" or shell("wm", "size") != "Physical size: 1080x2400":
        raise RuntimeError("Expected stock Pixel 7 size and density without overrides")
    font = shell("settings", "get", "system", "font_scale")
    ACTUAL.mkdir(exist_ok=True)
    if args.record:
        BASE.mkdir(exist_ok=True)
    failed = []
    with ExitStack() as stack:
        launch(stack)
        stack.callback(shell, "wm", "size", "reset")
        if font == "null":
            stack.callback(shell, "settings", "delete", "system", "font_scale")
        else:
            stack.callback(shell, "settings", "put", "system", "font_scale", font)
        stack.callback(shell, "am", "force-stop", EXPO)
        # Keep the cold-start allowance until the first successful frame.
        startup_timeout = 120
        for width, height in [(840, 2020), (945, 2100), (1080, 2400)]:
            if args.quick and width == 945:
                continue
            for scale in ([1.3] if args.quick else [1.0, 1.15, 1.3]):
                print("Testing",width, scale, flush=True)
                shell("am", "force-stop", EXPO)
                shell("wm", "size", "reset" if width == 1080 else f"{width}x{height}")
                current = shell("settings", "get", "system", "font_scale")
                if current == "null" or float(current) != scale:
                    shell("settings", "put", "system", "font_scale", str(scale))
                time.sleep(1)
                for attempt in range(2):
                    try:
                        shell("am", "start", "-S", "-W", "-a", "android.intent.action.VIEW",
                              "-d", "exp://127.0.0.1:18981", EXPO)
                        frame(timeout=startup_timeout)
                        startup_timeout = 40
                        break
                    except subprocess.SubprocessError as error:
                        if attempt:
                            raise RuntimeError(f"ADB failed during Expo startup after two attempts: {error}") from error
                    except RuntimeError:
                        if attempt:
                            raise
                time.sleep(2)
                for page in PAGES:
                    name = f"{width}-{round(scale * 100)}-{page}.png"
                    group = page.partition("-")[2] or "actions"
                    if args.only and args.only != group:
                        continue
                    record = bool(args.record and ("all" in args.record or group in args.record))
                    snapshot = capture(page, width, scale)
                    if group == "help" and width == 1080 and scale == 1.3:
                        check_labels(page)
                    ok = compare(snapshot, name, record)
                    print(name, "DIFF" if not ok else "RECORDED" if record else "PASS", flush=True)
                    if not ok:
                        failed.append(name)
    if failed:
        raise SystemExit(f"{len(failed)} snapshot(s) missing or changed")


if __name__ == "__main__":
    try:
        main()
    except RuntimeError as error:
        raise SystemExit(str(error)) from None
