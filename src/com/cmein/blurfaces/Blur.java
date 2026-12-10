package com.cmein.blurfaces;

import android.graphics.Bitmap;
import android.graphics.Rect;

/**
 * The part that actually destroys the pixels.
 *
 * <p>Plain Java over an int[] taken out of the Bitmap and written straight back
 * into it. No RenderScript, which Android removed, and no library: averaging is
 * the one operation that genuinely throws detail away rather than hiding it, and
 * a box blur run three times is close enough to a Gaussian that nobody can tell.
 *
 * <p>A heavy blur is done on a shrunken copy of the region and scaled back up,
 * which is both much faster and more destructive than a wide sweep at full size.
 * The region is reduced to roughly a 64 pixel short edge whatever its real size,
 * so the work per frame is constant and the drag stays smooth.
 *
 * <p>Both effects are scaled to the region's own size rather than to the image, so
 * the preview on screen and the full size copy that gets saved look the same, and
 * a small region is hidden just as thoroughly as a large one.
 */
final class Blur {

    /** Box blur passes. Three is the usual approximation of a Gaussian. */
    private static final int PASSES = 3;

    /** The short edge, in pixels, that a region is shrunk to before blurring. */
    private static final int WORKING_EDGE = 64;

    private Blur() {
    }

    /** Applies every region to this bitmap, in place, in the order they were made. */
    static void applyAll(Bitmap bitmap, Iterable<Region> regions) {
        for (Region region : regions) {
            apply(bitmap, region);
        }
    }

    static void apply(Bitmap bitmap, Region region) {
        Rect rect = region.pixelsIn(bitmap.getWidth(), bitmap.getHeight());
        int shortEdge = Math.min(rect.width(), rect.height());
        if (region.mode == Region.PIXELATE) {
            pixelate(bitmap, rect, blockFor(shortEdge, region.strength));
        } else {
            blur(bitmap, rect, radiusFor(shortEdge, region.strength));
        }
    }

    /** Blur radius in pixels: a fifth of the region's short edge at full strength. */
    static int radiusFor(int shortEdge, float strength) {
        return Math.max(2, Math.round(shortEdge * (0.035f + 0.17f * clamp01(strength))));
    }

    /** Mosaic block in pixels: about four blocks across at full strength. */
    static int blockFor(int shortEdge, float strength) {
        int block = Math.round(shortEdge * (0.06f + 0.20f * clamp01(strength)));
        return Math.max(2, Math.min(block, shortEdge));
    }

    // --- blur ----------------------------------------------------------------

    /**
     * Blurs one rectangle. The window of pixels read is grown by the radius on
     * every side so the blur has real neighbours to average and the region does not
     * come out with a lighter frame around its edge. Only the inner rectangle is
     * written back.
     */
    private static void blur(Bitmap bitmap, Rect rect, int radius) {
        int x0 = Math.max(0, rect.left - radius);
        int y0 = Math.max(0, rect.top - radius);
        int x1 = Math.min(bitmap.getWidth(), rect.right + radius);
        int y1 = Math.min(bitmap.getHeight(), rect.bottom + radius);
        int w = x1 - x0, h = y1 - y0;
        if (w < 2 || h < 2) {
            return;
        }

        int[] window = new int[w * h];
        bitmap.getPixels(window, 0, w, x0, y0, w, h);

        int shrink = Math.max(1, Math.min(w, h) / WORKING_EDGE);
        if (shrink == 1) {
            boxBlur(window, w, h, radius);
        } else {
            int sw = Math.max(2, w / shrink), sh = Math.max(2, h / shrink);
            int[] small = shrinkTo(window, w, h, sw, sh);
            boxBlur(small, sw, sh, Math.max(2, Math.round((float) radius * sw / w)));
            growInto(small, sw, sh, window, w, h);
        }

        int offset = (rect.top - y0) * w + (rect.left - x0);
        bitmap.setPixels(window, offset, w, rect.left, rect.top, rect.width(), rect.height());
    }

    private static void boxBlur(int[] pixels, int w, int h, int radius) {
        int r = Math.max(1, Math.min(radius, Math.min(w, h) / 2));
        int[] scratch = new int[pixels.length];
        for (int pass = 0; pass < PASSES; pass++) {
            horizontal(pixels, scratch, w, h, r);
            vertical(scratch, pixels, w, h, r);
        }
    }

    private static void horizontal(int[] src, int[] dst, int w, int h, int r) {
        int div = r + r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = src[row + clamp(i, 0, w - 1)];
                sr += (c >> 16) & 0xFF;
                sg += (c >> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int x = 0; x < w; x++) {
                dst[row + x] = 0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int out = src[row + clamp(x - r, 0, w - 1)];
                int in = src[row + clamp(x + r + 1, 0, w - 1)];
                sr += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                sg += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                sb += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    private static void vertical(int[] src, int[] dst, int w, int h, int r) {
        int div = r + r + 1;
        for (int x = 0; x < w; x++) {
            int sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = src[clamp(i, 0, h - 1) * w + x];
                sr += (c >> 16) & 0xFF;
                sg += (c >> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int y = 0; y < h; y++) {
                dst[y * w + x] = 0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int out = src[clamp(y - r, 0, h - 1) * w + x];
                int in = src[clamp(y + r + 1, 0, h - 1) * w + x];
                sr += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                sg += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                sb += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    /** Box-averaging shrink: every destination pixel is the mean of its source block. */
    private static int[] shrinkTo(int[] src, int w, int h, int sw, int sh) {
        int[] out = new int[sw * sh];
        for (int y = 0; y < sh; y++) {
            int y0 = y * h / sh, y1 = Math.max(y0 + 1, (y + 1) * h / sh);
            for (int x = 0; x < sw; x++) {
                int x0 = x * w / sw, x1 = Math.max(x0 + 1, (x + 1) * w / sw);
                int sr = 0, sg = 0, sb = 0, n = (y1 - y0) * (x1 - x0);
                for (int sy = y0; sy < y1; sy++) {
                    int row = sy * w;
                    for (int sx = x0; sx < x1; sx++) {
                        int c = src[row + sx];
                        sr += (c >> 16) & 0xFF;
                        sg += (c >> 8) & 0xFF;
                        sb += c & 0xFF;
                    }
                }
                out[y * sw + x] = 0xFF000000 | ((sr / n) << 16) | ((sg / n) << 8) | (sb / n);
            }
        }
        return out;
    }

    /** Bilinear grow back to the window's size, so no block edges show. */
    private static void growInto(int[] src, int sw, int sh, int[] dst, int w, int h) {
        float xStep = (float) sw / w, yStep = (float) sh / h;
        for (int y = 0; y < h; y++) {
            float fy = (y + 0.5f) * yStep - 0.5f;
            int y0 = (int) Math.floor(fy);
            float wy = fy - y0;
            int ya = clamp(y0, 0, sh - 1), yb = clamp(y0 + 1, 0, sh - 1);
            int rowA = ya * sw, rowB = yb * sw, row = y * w;
            for (int x = 0; x < w; x++) {
                float fx = (x + 0.5f) * xStep - 0.5f;
                int x0 = (int) Math.floor(fx);
                float wx = fx - x0;
                int xa = clamp(x0, 0, sw - 1), xb = clamp(x0 + 1, 0, sw - 1);
                dst[row + x] = mix(
                        mix(src[rowA + xa], src[rowA + xb], wx),
                        mix(src[rowB + xa], src[rowB + xb], wx), wy);
            }
        }
    }

    private static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * t);
        int g = (int) (((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * t);
        int bl = (int) ((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    // --- pixelate ------------------------------------------------------------

    /**
     * Replaces each block inside the rectangle with the average of that block.
     * Blocks are laid out from the region's own top left corner, so the mosaic
     * looks deliberate instead of cut off by the image grid.
     */
    private static void pixelate(Bitmap bitmap, Rect rect, int block) {
        int w = rect.width(), h = rect.height();
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, rect.left, rect.top, w, h);

        for (int by = 0; by < h; by += block) {
            int bh = Math.min(block, h - by);
            for (int bx = 0; bx < w; bx += block) {
                int bw = Math.min(block, w - bx);
                int sr = 0, sg = 0, sb = 0, n = bw * bh;
                for (int y = by; y < by + bh; y++) {
                    int row = y * w;
                    for (int x = bx; x < bx + bw; x++) {
                        int c = pixels[row + x];
                        sr += (c >> 16) & 0xFF;
                        sg += (c >> 8) & 0xFF;
                        sb += c & 0xFF;
                    }
                }
                int avg = 0xFF000000 | ((sr / n) << 16) | ((sg / n) << 8) | (sb / n);
                for (int y = by; y < by + bh; y++) {
                    int row = y * w;
                    for (int x = bx; x < bx + bw; x++) {
                        pixels[row + x] = avg;
                    }
                }
            }
        }
        bitmap.setPixels(pixels, 0, w, rect.left, rect.top, w, h);
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
