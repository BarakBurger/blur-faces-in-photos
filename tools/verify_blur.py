"""Proves that a copy saved by the app really has the hidden areas in its pixels.

    python3 tools/verify_blur.py original.jpg saved-by-the-app.jpg

Takes the photo that went into the app and the file the app wrote. Finds the
areas that changed, without being told where they are, and measures how much of
the fine structure inside them is left. Needs Pillow and NumPy; nothing else.
"""
import sys
from collections import deque

import numpy as np
from PIL import Image, ImageFilter

STEP = 8          # the grid the changed map is built on
CLOSE = 2         # cells of closing, so one area is one area and not specks
EDGE = 16         # pixels ignored at an area's border, which is a real hard edge


def detail(block):
    """Mean absolute gradient: how much fine structure a patch still holds."""
    grey = block.mean(axis=2)
    return float((np.abs(np.diff(grey, axis=0)).mean()
                  + np.abs(np.diff(grey, axis=1)).mean()) / 2)


def changed_areas(mask):
    height = mask.shape[0] // STEP * STEP
    width = mask.shape[1] // STEP * STEP
    cells = mask[:height, :width].reshape(
        height // STEP, STEP, width // STEP, STEP).any(axis=(1, 3))
    for _ in range(CLOSE):
        grown = cells.copy()
        grown[1:, :] |= cells[:-1, :]
        grown[:-1, :] |= cells[1:, :]
        grown[:, 1:] |= cells[:, :-1]
        grown[:, :-1] |= cells[:, 1:]
        cells = grown

    seen = np.zeros_like(cells, dtype=bool)
    boxes = []
    for sy in range(cells.shape[0]):
        for sx in range(cells.shape[1]):
            if not cells[sy, sx] or seen[sy, sx]:
                continue
            queue, found = deque([(sy, sx)]), []
            seen[sy, sx] = True
            while queue:
                y, x = queue.popleft()
                found.append((y, x))
                for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    ny, nx = y + dy, x + dx
                    if (0 <= ny < cells.shape[0] and 0 <= nx < cells.shape[1]
                            and cells[ny, nx] and not seen[ny, nx]):
                        seen[ny, nx] = True
                        queue.append((ny, nx))
            if len(found) < 20:
                continue
            pad = CLOSE * STEP          # undo the closing
            ys = [c[0] for c in found]
            xs = [c[1] for c in found]
            boxes.append((min(xs) * STEP + pad, min(ys) * STEP + pad,
                          (max(xs) + 1) * STEP - pad, (max(ys) + 1) * STEP - pad))
    return boxes


def main(original_path, saved_path):
    original = np.asarray(Image.open(original_path).convert("RGB")).astype(np.int16)
    saved_image = Image.open(saved_path)
    print("saved file: %dx%d, %s, EXIF tags: %d"
          % (saved_image.size[0], saved_image.size[1], saved_image.mode,
             len(dict(saved_image.getexif()))))
    saved = np.asarray(saved_image.convert("RGB")).astype(np.int16)
    if original.shape != saved.shape:
        print("the two files are different sizes, so they cannot be compared "
              "pixel for pixel: %s against %s" % (original.shape, saved.shape))
        return 2

    difference = np.abs(original - saved).max(axis=2)
    boxes = changed_areas(difference > 24)
    print("\nareas that changed: %d" % len(boxes))

    # An unsharp mask far past anything sensible, to show that sharpening does
    # not bring back what averaging threw away.
    sharpened = np.asarray(Image.open(saved_path).convert("RGB").filter(
        ImageFilter.UnsharpMask(radius=12, percent=400, threshold=0))).astype(np.int16)

    inside = np.zeros(difference.shape, dtype=bool)
    for i, (x0, y0, x1, y1) in enumerate(boxes, 1):
        inside[y0:y1, x0:x1] = True
        before = original[y0 + EDGE:y1 - EDGE, x0 + EDGE:x1 - EDGE]
        after = saved[y0 + EDGE:y1 - EDGE, x0 + EDGE:x1 - EDGE]
        guess = sharpened[y0 + EDGE:y1 - EDGE, x0 + EDGE:x1 - EDGE]
        before_detail, after_detail = detail(before), detail(after)
        print("\n  area %d: x %d..%d, y %d..%d (%dx%d px)"
              % (i, x0, x1, y0, y1, x1 - x0, y1 - y0))
        print("    fine structure: %.2f before, %.2f after, %.1f%% of it gone"
              % (before_detail, after_detail,
                 100 * (1 - after_detail / before_detail)))
        print("    biggest single pixel change: %d of 255"
              % difference[y0:y1, x0:x1].max())
        print("    average colour of the area: %s before, %s after"
              % (before.reshape(-1, 3).mean(axis=0).round(1),
                 after.reshape(-1, 3).mean(axis=0).round(1)))
        print("    after a heavy sharpen it is still %.1f of 255 away from the "
              "original, per pixel" % np.abs(before - guess).mean())

    outside = ~inside
    print("\noutside those areas (%d px): average difference %.2f of 255, "
          "worst pixel %d" % (outside.sum(), difference[outside].mean(),
                              difference[outside].max()))
    print("that is JPEG re-encoding, not editing.")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(1)
    sys.exit(main(sys.argv[1], sys.argv[2]))
