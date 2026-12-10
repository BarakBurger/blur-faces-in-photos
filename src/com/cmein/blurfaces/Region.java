package com.cmein.blurfaces;

import android.graphics.Rect;
import android.graphics.RectF;

/**
 * One rectangle the person wants hidden, held in normalised image coordinates
 * (0..1 on each edge) rather than in screen pixels.
 *
 * <p>That matters twice over: the same region survives a rotation or a resize of
 * the view, and the preview on screen and the saved full size copy are produced
 * from exactly the same numbers, so what you see is what gets written.
 */
final class Region {

    static final int BLUR = 0, PIXELATE = 1;

    final RectF bounds = new RectF();
    int mode;
    /** 0..1. Scaled to the region's own size, so a small region blurs as hard. */
    float strength;

    Region(float left, float top, float right, float bottom, int mode, float strength) {
        bounds.set(left, top, right, bottom);
        this.mode = mode;
        this.strength = strength;
    }

    Region(Region other) {
        bounds.set(other.bounds);
        mode = other.mode;
        strength = other.strength;
    }

    /** This region as whole pixels inside a bitmap of the given size. */
    Rect pixelsIn(int width, int height) {
        Rect r = new Rect(
                Math.round(bounds.left * width),
                Math.round(bounds.top * height),
                Math.round(bounds.right * width),
                Math.round(bounds.bottom * height));
        r.left = clamp(r.left, 0, width);
        r.top = clamp(r.top, 0, height);
        r.right = clamp(r.right, r.left + 1, width);
        r.bottom = clamp(r.bottom, r.top + 1, height);
        return r;
    }

    /** Keeps the rectangle the right way round and inside the image. */
    void normalise(float minWidth, float minHeight) {
        if (bounds.right < bounds.left) {
            float t = bounds.left;
            bounds.left = bounds.right;
            bounds.right = t;
        }
        if (bounds.bottom < bounds.top) {
            float t = bounds.top;
            bounds.top = bounds.bottom;
            bounds.bottom = t;
        }
        if (bounds.width() < minWidth) {
            float cx = bounds.centerX();
            bounds.left = cx - minWidth / 2f;
            bounds.right = cx + minWidth / 2f;
        }
        if (bounds.height() < minHeight) {
            float cy = bounds.centerY();
            bounds.top = cy - minHeight / 2f;
            bounds.bottom = cy + minHeight / 2f;
        }
        shiftInside();
    }

    /** Slides the region back into the image without changing its size. */
    void shiftInside() {
        float w = Math.min(bounds.width(), 1f);
        float h = Math.min(bounds.height(), 1f);
        float left = clamp(bounds.left, 0f, 1f - w);
        float top = clamp(bounds.top, 0f, 1f - h);
        bounds.set(left, top, left + w, top + h);
    }

    static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
