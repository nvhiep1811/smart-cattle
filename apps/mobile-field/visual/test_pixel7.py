"""Offline regression tests for the visual runner; never contact a device."""
import io
import subprocess
import unittest
from contextlib import ExitStack, redirect_stderr
from http.client import IncompleteRead
from urllib.error import URLError
from unittest.mock import patch

from PIL import Image

import badge_geometry
import pixel7


class VisualRunnerTests(unittest.TestCase):
    def test_startup_retries_adb_timeout_once_then_restores_display(self):
        def shell(*args):
            return {("wm", "density"): "Physical density: 420",
                    ("wm", "size"): "Physical size: 1080x2400"}.get(args, "1.0")

        timeout = subprocess.TimeoutExpired(["adb", "exec-out", "screencap", "-p"], 20)
        with (patch("sys.argv", ["pixel7.py", "--quick"]),
              patch.object(pixel7, "adb", side_effect=["SmartCattle-Test", timeout, timeout]),
              patch.object(pixel7, "launch"), patch.object(pixel7, "shell", side_effect=shell) as device,
              patch.object(pixel7, "ACTUAL"), patch("time.sleep")):
            with self.assertRaisesRegex(RuntimeError, "ADB"):
                pixel7.main()
        commands = [call.args for call in device.call_args_list]
        self.assertEqual(sum(cmd[:2] == ("am", "start") for cmd in commands), 2)
        self.assertIn(("settings", "put", "system", "font_scale", "1.0"), commands)
        self.assertIn(("wm", "size", "reset"), commands)

    def test_scan_waits_for_all_three_cards_even_when_two_frames_match(self):
        full = Image.new("RGB", (200, 320), "white")
        full.putpixel((190, 3), (23, 100, 211))
        for y in (10, 110, 210):
            full.paste("#1a4233", (10, y, 190, y + 80))
        partial = full.copy()
        partial.paste("white", (0, 210, 200, 310))
        early = (partial, 0, 10, 290)
        ready = (full, 0, 10, 290)
        with (patch.object(pixel7, "frame", side_effect=[early] * 3 + [ready] * 2),
              patch.object(pixel7, "tab_center", return_value=(50, 25)),
              patch.object(pixel7, "shell"), patch("time.sleep")):
            self.assertEqual(pixel7.capture("en-scan", 200, 1.0), full.crop((0, 10, 200, 290)))

    def test_cold_bundle_has_time_to_load_before_relaunch(self):
        def shell(*args):
            return {("wm", "density"): "Physical density: 420",
                    ("wm", "size"): "Physical size: 1080x2400"}.get(args, "1.0")

        with (patch("sys.argv", ["pixel7.py", "--quick"]),
              patch.object(pixel7, "adb", return_value="SmartCattle-Test"),
              patch.object(pixel7, "launch"), patch.object(pixel7, "shell", shell),
              patch.object(pixel7, "ACTUAL"), patch("time.sleep"),
              patch.object(pixel7, "frame", side_effect=RuntimeError("timeout")) as frame):
            with self.assertRaisesRegex(RuntimeError, "timeout"):
                pixel7.main()
        self.assertGreaterEqual(frame.call_args_list[0].kwargs["timeout"], 90)
        self.assertEqual(frame.call_args_list[1].kwargs["timeout"], 120)

    def test_capture_recovers_when_markers_are_temporarily_missing(self):
        image = Image.new("RGB", (200, 320), "white")
        image.putpixel((190, 3), (23, 100, 211))
        ready = (image, 0, 10, 290)
        missing = RuntimeError("missing markers")
        with (patch.object(pixel7, "frame", side_effect=[ready, missing, missing, ready, ready, ready]),
              patch.object(pixel7, "tab_center", return_value=(50, 25)),
              patch.object(pixel7, "shell") as tap, patch("time.sleep")):
            self.assertEqual(pixel7.capture("vi", 200, 1.0), image.crop((0, 10, 200, 290)))
            self.assertEqual(tap.call_count, 2)

    def test_tab_target_requires_a_unique_enabled_expo_control(self):
        node = (b'<node package="host.exp.exponent" content-desc="vi-scan" '
                b'enabled="true" clickable="true" bounds="[101,60][201,160]"/>')
        foreign = node.replace(b"host.exp.exponent", b"another.app")
        for nodes, expected in [(foreign + node, (151, 110)), (node + node, None),
                                (foreign, None),
                                (node.replace(b'enabled="true"', b'enabled="false"'), None),
                                (node.replace(b'clickable="true"', b'clickable="false"'), None)]:
            xml = b'<?xml version="1.0"?><hierarchy>' + nodes + b'</hierarchy>done'
            with self.subTest(nodes=nodes), patch.object(pixel7, "adb", return_value=xml):
                if expected:
                    self.assertEqual(pixel7.tab_center("vi-scan"), expected)
                else:
                    with self.assertRaises(RuntimeError):
                        pixel7.tab_center("vi-scan")

    def test_unavailable_metro_fails_before_adb(self):
        for error in (URLError("refused"), TimeoutError(), IncompleteRead(b"partial")):
            with self.subTest(error=error), patch.object(pixel7, "urlopen", side_effect=error), \
                    patch.object(pixel7, "adb") as adb, ExitStack() as stack:
                with self.assertRaisesRegex(RuntimeError, "Start the visual Metro server first"):
                    pixel7.launch(stack)
                adb.assert_not_called()

    def test_oversized_metro_status_is_not_accepted(self):
        response = io.BytesIO(b"packager-status:running" + b" " * 256)
        with patch.object(pixel7, "urlopen", return_value=response), \
                patch.object(pixel7, "adb") as adb, ExitStack() as stack:
            with self.assertRaisesRegex(RuntimeError, "Start the visual Metro server first"):
                pixel7.launch(stack)
            adb.assert_not_called()

    def test_record_rejects_round_filter_and_tab_counts(self):
        name = "1080-130-vi-help.png"
        with Image.open(pixel7.BASE / name) as source:
            image = source.convert("RGB")
        targets = badge_geometry.badges(image)[7:]
        self.assertEqual(len(targets), 2)
        for box in targets:
            left, top, _, bottom = box
            size = bottom - top
            sample = image.copy()
            sample.paste("white", box)
            sample.paste(image.crop(box).resize((size, size)), (left, top))
            with self.subTest(box=box), patch.object(sample, "save") as save, \
                    redirect_stderr(io.StringIO()) as errors:
                self.assertFalse(pixel7.compare(sample, name, record=True))
                save.assert_called_once_with(pixel7.ACTUAL / name)
                self.assertIn("Wrong shape", errors.getvalue())

    def test_frame_ignores_stray_marker_pixels(self):
        image = Image.new("RGB", (200, 200), "white")
        image.putpixel((10, 1), (0, 204, 255))
        image.paste("#aa00ff", (0, 60, 200, 70))
        image.putpixel((10, 90), (170, 0, 255))
        image.putpixel((10, 100), (0, 204, 255))
        image.paste("#00ccff", (0, 150, 200, 160))
        data = io.BytesIO()
        image.save(data, "PNG")
        with patch.object(pixel7, "adb", return_value=data.getvalue()):
            self.assertEqual(pixel7.frame("vi", timeout=1)[1:], (60, 70, 150))

    def test_rgba_digits_on_active_and_muted_fills(self):
        for color, ink in [(badge_geometry.GREEN, "white"), (badge_geometry.MUTED, "black")]:
            tile = Image.new("RGBA", (32, 32), color)
            tile.paste(ink, (14, 8, 18, 24))
            self.assertEqual(badge_geometry.measure(tile, (0, 0, 32, 32), color), (0, 0))

    def test_reverse_mapping_ownership(self):
        port = "tcp:18981"
        with patch.object(pixel7, "urlopen") as metro, patch.object(pixel7, "adb") as adb:
            metro.return_value.__enter__.return_value.read.return_value = b"packager-status:running"
            adb.return_value = f"UsbFfs {port} {port}"
            with ExitStack() as stack:
                pixel7.launch(stack)
            adb.assert_called_once_with("reverse", "--list")
            adb.return_value = f"UsbFfs {port} tcp:9090"
            with self.assertRaises(RuntimeError), ExitStack() as stack:
                pixel7.launch(stack)
            adb.return_value = ""
            with ExitStack() as stack:
                pixel7.launch(stack)
                adb.assert_called_with("reverse", "--no-rebind", port, port)
            adb.assert_called_with("reverse", "--remove", port)

    def test_unset_font_is_restored_on_capture_failure(self):
        settings = {}

        def shell(*args):
            if args[:2] == ("wm", "density"):
                return "Physical density: 420"
            if args == ("wm", "size"):
                return "Physical size: 1080x2400"
            if args[:2] == ("settings", "get"):
                return settings.get("font_scale", "null")
            if args[:2] == ("settings", "put"):
                settings["font_scale"] = args[-1]
            if args[:2] == ("settings", "delete"):
                settings.pop("font_scale", None)

        with (patch("sys.argv", ["pixel7.py", "--quick"]),
              patch.object(pixel7, "adb", return_value="SmartCattle-Test"),
              patch.object(pixel7, "launch"), patch.object(pixel7, "shell", shell),
              patch.object(pixel7, "ACTUAL"), patch("time.sleep"),
              patch.object(pixel7, "frame", side_effect=RuntimeError("no frame"))):
            with self.assertRaisesRegex(RuntimeError, "no frame"):
                pixel7.main()
        self.assertEqual(settings, {})
