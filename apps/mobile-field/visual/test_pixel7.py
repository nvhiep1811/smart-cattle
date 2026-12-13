"""Offline regression tests for the visual runner; never contact a device."""
import io
import unittest
from contextlib import ExitStack
from unittest.mock import patch

from PIL import Image

import badge_geometry
import pixel7


class VisualRunnerTests(unittest.TestCase):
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
