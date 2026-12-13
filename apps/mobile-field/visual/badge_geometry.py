"""Measure visible digits, not the React Native text box. Pixel 7 at 420 dpi."""
from PIL import ImageChops, ImageColor, ImageDraw

GREEN = "#00875a"
MUTED = "#d5d9d6"


def badges(image, color=GREEN):
    """Isolate solid badge backgrounds from the larger buttons and tiny icon strokes."""
    rgb = ImageColor.getrgb(color)
    channels = [channel.point(lambda p: 255 if p == target else 0)
                for channel, target in zip(image.split(), rgb)]
    mask = ImageChops.darker(ImageChops.darker(*channels[:2]), channels[2])
    # A probe every 5 px is enough for the smallest 28px disk.
    boxes = []
    for y in range(0, image.height, 5):
        for x in range(0, image.width, 5):
            if mask.getpixel((x, y)) != 255:
                continue
            ImageDraw.floodfill(mask, (x, y), 128)
            region = mask.crop((max(0, x-110), max(0, y-65), x+110, y+65))
            # A wider control is not a badge.
            region = region.point(lambda p: 255 if p == 128 else 0)
            box = region.getbbox()
            if box:
                l, t, r, b = box
                if (24 <= b-t <= 62 and b-t-2 <= r-l <= 105
                        and region.histogram()[255] > (r-l)*(b-t)*0.48):
                    boxes.append((l+max(0, x-110), t+max(0, y-65),
                                  r+max(0, x-110), b+max(0, y-65)))
            ImageDraw.floodfill(mask, (x, y), 0)
    return sorted(boxes, key=lambda box: (box[1], box[0]))


def measure(image, box, color=GREEN):
    tile = image.crop(box).convert("RGB")
    # Only measure ink enclosed by the fill, never the antialiased rounded corners.
    background = ImageColor.getrgb(color)
    ink = []
    for y in range(tile.height):
        row = [tile.getpixel((x, y)) for x in range(tile.width)]
        fill = [x for x, rgb in enumerate(row) if rgb == background]
        if not fill:
            continue
        for x in range(fill[0], fill[-1]):
            is_ink = max(row[x]) < 115 if color == MUTED else min(row[x]) > 150
            if is_ink:
                ink.append((x, y))
    if not ink:
        raise ValueError(f"Badge has no digits: {box}")
    xs, ys = zip(*ink)
    return ((min(xs)+max(xs)+1-tile.width)/2, (min(ys)+max(ys)+1-tile.height)/2)


def validate_badges(image, support):
    """Check the count, shapes and ink offsets even when recording new goldens."""
    green = badges(image)
    expected = 9 if support else 3
    if len(green) != expected:
        raise ValueError(f"Expected {expected} green badges, found {len(green)}: {green}")
    # Boundary row is ordered by x (minor y rounding varies by device).
    # Remaining counts are all multi-digit, including the selected filter and tab.
    if support:
        green = sorted(green[:7]) + green[7:]
    targets = [(box, GREEN) for box in green]
    muted = badges(image, MUTED)
    if len(muted) != 2:
        raise ValueError(f"Expected two inactive filter counts, found {muted}")
    targets.extend((box, MUTED) for box in muted)
    if support:
        for color in ("#be123c", "#b45309"):  # TaskHeader bell and pending upload
            boxes = badges(image, color)
            if len(boxes) != 1:
                raise ValueError(f"Expected one {color} badge, found {boxes}")
            targets.append((boxes[0], color))
    for index, (box, color) in enumerate(targets):
        # Only 1, 8 and 9 in the support boundary row should be circular.
        single = support and index < 3
        l, t, r, b = box
        extra = (r-l) - (b-t)
        if (single and abs(extra) > 2) or (not single and extra < 3):
            raise ValueError(f"Wrong shape for {'single' if single else 'multi'}-digit badge: {box}")
        dx, dy = measure(image, box, color)
        # 2.5 physical pixels is less than 1 dp at 420 dpi. Allow glyph side bearings.
        if max(abs(dx), abs(dy)) > 2.5:
            raise ValueError(f"Off-center badge {box}: dx={dx}px dy={dy}px")
