package com.cmein.blurfaces;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * The photo, the regions drawn over it, and every gesture that puts them there.
 *
 * <p>Regions are kept in normalised coordinates by {@link Region}, so this view is
 * only ever mapping between the fitted image rectangle on screen and 0..1. What is
 * drawn is a real composite: the display sized copy of the photo with the blur or
 * the mosaic already baked into it, rebuilt as the finger moves, so the preview is
 * never a translucent rectangle standing in for the result.
 *
 * <p>The gesture rules, which are most of the feel of the app:
 * <ul>
 *   <li>A drag on empty photo draws a new region, but only once the finger has
 *       passed a threshold, so a tap cannot leave a sliver behind.</li>
 *   <li>A tap on empty photo places a region of a sensible size where you tapped.
 *       That is also the way to work without dragging at all.</li>
 *   <li>A tap on a region selects it; a drag from inside it moves it.</li>
 *   <li>The four corners of the selected region are grab handles, with a touch
 *       area well past the 44dp floor and larger than they look.</li>
 *   <li>Nothing can be made smaller than a thumb, or dragged out of the photo.</li>
 * </ul>
 */
public class EditorView extends View {

    /** What the surrounding screen needs to know. */
    interface Listener {
        /** About to change the regions: the right moment to take an undo snapshot. */
        void onBeforeChange();

        /** The regions or the selection changed. */
        void onEditorChanged();
    }

    private static final int NONE = 0, PENDING_CREATE = 1, PENDING_MOVE = 2,
            CREATE = 3, MOVE = 4, RESIZE = 5;

    private final Design design;
    private final List<Region> regions = new ArrayList<Region>();
    private final RectF imageRect = new RectF();

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guide = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghost = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Listener listener;
    private Bitmap source, display, composite;
    private Canvas compositeCanvas;

    private int selected = -1;
    private int newMode = Region.BLUR;
    private float newStrength = 0.65f;

    private int gesture = NONE;
    private float downX, downY;
    private final RectF downBounds = new RectF();
    private float anchorX, anchorY;
    private boolean grabbedHandle;
    private ValueAnimator pop;
    private float popPhase = 1f;

    EditorView(Context ctx, Design design) {
        super(ctx);
        this.design = design;
        setFocusable(true);
        setClickable(true);

        stroke.setStyle(Paint.Style.STROKE);
        fill.setStyle(Paint.Style.FILL);
        guide.setStyle(Paint.Style.STROKE);
        guide.setStrokeWidth(Math.max(1, design.dp(1)));
        guide.setColor(Design.withAlpha(design.hidden, 150));
        hint.setColor(design.muted);
        hint.setTextAlign(Paint.Align.CENTER);
        hint.setTextSize(design.dp(14));
        hint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        ghost.setStyle(Paint.Style.STROKE);
        ghost.setStrokeWidth(design.dp(2));
        ghost.setColor(Design.withAlpha(design.hidden, 140));
        ghost.setPathEffect(new DashPathEffect(
                new float[]{design.dp(9), design.dp(7)}, 0));
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    // --- the photo -----------------------------------------------------------

    /** Hands this view a new photo and clears everything drawn on the old one. */
    void setPhoto(Bitmap bitmap) {
        source = bitmap;
        regions.clear();
        selected = -1;
        gesture = NONE;
        recycleDerived();
        if (getWidth() > 0) {
            layoutPhoto();
        }
        describe();
        invalidate();
    }

    boolean hasPhoto() {
        return source != null;
    }

    /** The working bitmap the saved copy is made from. */
    Bitmap photo() {
        return source;
    }

    private void recycleDerived() {
        compositeCanvas = null;
        if (display != null) {
            display.recycle();
            display = null;
        }
        if (composite != null) {
            composite.recycle();
            composite = null;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (source != null) {
            layoutPhoto();
        }
    }

    /**
     * Fits the photo inside the view and builds the two bitmaps the preview needs:
     * one scaled copy of the photo, and one mutable copy to bake the regions into.
     */
    private void layoutPhoto() {
        float availW = getWidth() - getPaddingLeft() - getPaddingRight();
        float availH = getHeight() - getPaddingTop() - getPaddingBottom();
        if (availW < 2 || availH < 2) {
            return;
        }
        float scale = Math.min(availW / source.getWidth(), availH / source.getHeight());
        int w = Math.max(2, Math.round(source.getWidth() * scale));
        int h = Math.max(2, Math.round(source.getHeight() * scale));
        imageRect.set(0, 0, w, h);
        imageRect.offset(getPaddingLeft() + (availW - w) / 2f,
                getPaddingTop() + (availH - h) / 2f);

        if (display == null || display.getWidth() != w || display.getHeight() != h) {
            recycleDerived();
            display = Bitmap.createScaledBitmap(source, w, h, true);
            composite = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            compositeCanvas = new Canvas(composite);
        }
        render();
    }

    /** Rebuilds the preview: the photo, with every region actually applied to it. */
    private void render() {
        if (composite == null) {
            return;
        }
        compositeCanvas.drawBitmap(display, 0, 0, null);
        Blur.applyAll(composite, regions);
    }

    // --- the regions ---------------------------------------------------------

    int regionCount() {
        return regions.size();
    }

    boolean hasSelection() {
        return selected >= 0 && selected < regions.size();
    }

    private Region active() {
        return hasSelection() ? regions.get(selected) : null;
    }

    /** The mode shown in the controls: the selected region's, or the next one's. */
    int currentMode() {
        return hasSelection() ? active().mode : newMode;
    }

    float currentStrength() {
        return hasSelection() ? active().strength : newStrength;
    }

    void setMode(int mode) {
        newMode = mode;
        if (hasSelection() && active().mode != mode) {
            beforeChange();
            active().mode = mode;
            afterChange();
        }
    }

    /** Called continuously while the slider moves, so it takes one snapshot only. */
    void setStrength(float strength, boolean first) {
        newStrength = strength;
        if (hasSelection() && active().strength != strength) {
            if (first) {
                beforeChange();
            }
            active().strength = strength;
            render();
            invalidate();
            if (!first) {
                describe();
            }
        }
    }

    void removeSelected() {
        if (!hasSelection()) {
            return;
        }
        beforeChange();
        regions.remove(selected);
        selected = regions.isEmpty() ? -1 : Math.min(selected, regions.size() - 1);
        afterChange();
    }

    void clearAll() {
        if (regions.isEmpty()) {
            return;
        }
        beforeChange();
        regions.clear();
        selected = -1;
        afterChange();
    }

    /** Moving the selected region without dragging it, one step at a time. */
    void nudgeSelected(int dx, int dy) {
        Region region = active();
        if (region == null) {
            return;
        }
        beforeChange();
        float step = design.dp(10);
        region.bounds.offset(dx * step / imageRect.width(), dy * step / imageRect.height());
        region.shiftInside();
        afterChange();
    }

    /** Resizing the selected region without dragging a handle. */
    void scaleSelected(float factor) {
        Region region = active();
        if (region == null) {
            return;
        }
        beforeChange();
        float cx = region.bounds.centerX(), cy = region.bounds.centerY();
        float w = Math.min(1f, region.bounds.width() * factor);
        float h = Math.min(1f, region.bounds.height() * factor);
        region.bounds.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        region.normalise(minWidth(), minHeight());
        afterChange();
    }

    /** A deep copy, for the undo stack. */
    List<Region> snapshot() {
        List<Region> copy = new ArrayList<Region>(regions.size());
        for (Region region : regions) {
            copy.add(new Region(region));
        }
        return copy;
    }

    void restore(List<Region> saved) {
        regions.clear();
        regions.addAll(saved);
        selected = regions.isEmpty() ? -1 : Math.min(selected, regions.size() - 1);
        afterChange();
    }

    private void beforeChange() {
        if (listener != null) {
            listener.onBeforeChange();
        }
    }

    private void afterChange() {
        render();
        describe();
        invalidate();
        if (listener != null) {
            listener.onEditorChanged();
        }
    }

    private float minWidth() {
        return design.dp(44) / imageRect.width();
    }

    private float minHeight() {
        return design.dp(44) / imageRect.height();
    }

    // --- gestures ------------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (source == null || imageRect.width() < 2) {
            return false;
        }
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return onDown(x, y);
            case MotionEvent.ACTION_MOVE:
                onMove(x, y);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                onUp(x, y, event.getActionMasked() == MotionEvent.ACTION_UP);
                return true;
            default:
                return true;
        }
    }

    private boolean onDown(float x, float y) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        downX = x;
        downY = y;
        grabbedHandle = false;

        Region current = active();
        if (current != null) {
            int corner = handleAt(current, x, y);
            if (corner >= 0) {
                // Drag a corner: the opposite corner stays put.
                RectF b = current.bounds;
                anchorX = (corner == 1 || corner == 3) ? b.left : b.right;
                anchorY = (corner == 2 || corner == 3) ? b.top : b.bottom;
                gesture = RESIZE;
                grabbedHandle = true;
                feedback();
                invalidate();
                return true;
            }
        }

        int under = regionAt(x, y);
        if (under >= 0) {
            boolean changed = under != selected;
            selected = under;
            downBounds.set(regions.get(under).bounds);
            gesture = PENDING_MOVE;
            if (changed) {
                feedback();
                popIn();
                describe();
                if (listener != null) {
                    listener.onEditorChanged();
                }
            }
            invalidate();
            return true;
        }

        if (selected != -1) {
            selected = -1;
            describe();
            if (listener != null) {
                listener.onEditorChanged();
            }
        }
        gesture = inside(x, y) ? PENDING_CREATE : NONE;
        invalidate();
        return true;
    }

    private void onMove(float x, float y) {
        float slop = design.dp(8);
        if (gesture == PENDING_CREATE || gesture == PENDING_MOVE) {
            if (Math.abs(x - downX) < slop && Math.abs(y - downY) < slop) {
                return;
            }
            beforeChange();
            if (gesture == PENDING_CREATE) {
                Region region = new Region(nx(downX), ny(downY), nx(x), ny(y),
                        newMode, newStrength);
                regions.add(region);
                selected = regions.size() - 1;
                gesture = CREATE;
                feedback();
            } else {
                gesture = MOVE;
                feedback();
            }
        }

        Region region = active();
        if (region == null) {
            return;
        }
        switch (gesture) {
            case CREATE:
                region.bounds.set(nx(downX), ny(downY), nx(x), ny(y));
                region.bounds.sort();
                break;
            case MOVE:
                region.bounds.set(downBounds);
                region.bounds.offset((x - downX) / imageRect.width(),
                        (y - downY) / imageRect.height());
                region.shiftInside();
                break;
            case RESIZE:
                region.bounds.set(anchorX, anchorY, nx(x), ny(y));
                region.bounds.sort();
                region.bounds.intersect(0f, 0f, 1f, 1f);
                break;
            default:
                return;
        }
        render();
        invalidate();
    }

    private void onUp(float x, float y, boolean committed) {
        boolean wasDragging = gesture == CREATE || gesture == MOVE || gesture == RESIZE;
        if (gesture == PENDING_CREATE && committed && inside(x, y)) {
            // A tap on empty photo: place a region here, no dragging needed.
            beforeChange();
            float side = 0.28f * Math.min(imageRect.width(), imageRect.height());
            float w = side / imageRect.width() / 2f, h = side / imageRect.height() / 2f;
            Region region = new Region(nx(x) - w, ny(y) - h, nx(x) + w, ny(y) + h,
                    newMode, newStrength);
            region.normalise(minWidth(), minHeight());
            regions.add(region);
            selected = regions.size() - 1;
            feedback();
            popIn();
            wasDragging = true;
        }
        if (wasDragging && hasSelection()) {
            active().normalise(minWidth(), minHeight());
        }
        gesture = NONE;
        grabbedHandle = false;
        if (wasDragging) {
            afterChange();
        } else {
            invalidate();
        }
    }

    private boolean inside(float x, float y) {
        return imageRect.contains(x, y);
    }

    private float nx(float viewX) {
        return (viewX - imageRect.left) / imageRect.width();
    }

    private float ny(float viewY) {
        return (viewY - imageRect.top) / imageRect.height();
    }

    private float vx(float n) {
        return imageRect.left + n * imageRect.width();
    }

    private float vy(float n) {
        return imageRect.top + n * imageRect.height();
    }

    private void viewRect(Region region, RectF out) {
        out.set(vx(region.bounds.left), vy(region.bounds.top),
                vx(region.bounds.right), vy(region.bounds.bottom));
    }

    /** Topmost region under the finger, so the newest one wins where they overlap. */
    private int regionAt(float x, float y) {
        RectF r = new RectF();
        for (int i = regions.size() - 1; i >= 0; i--) {
            viewRect(regions.get(i), r);
            if (r.contains(x, y)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Which corner handle is under the finger: 0 top left, 1 top right,
     * 2 bottom left, 3 bottom right, or -1. The grab area is deliberately larger
     * than the handle looks.
     */
    private int handleAt(Region region, float x, float y) {
        RectF r = new RectF();
        viewRect(region, r);
        float reach = design.dp(Design.HANDLE_TOUCH) / 2f;
        float[][] corners = {{r.left, r.top}, {r.right, r.top},
                {r.left, r.bottom}, {r.right, r.bottom}};
        int best = -1;
        float bestDistance = reach;
        for (int i = 0; i < corners.length; i++) {
            float distance = (float) Math.hypot(x - corners[i][0], y - corners[i][1]);
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    /**
     * A tick when a region is grabbed, created or selected. No override flag: if
     * the person has turned touch feedback off, they meant it.
     */
    private void feedback() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** A short settle on the new selection, skipped when animations are off. */
    private void popIn() {
        if (pop != null) {
            pop.cancel();
        }
        if (!design.motionAllowed()) {
            popPhase = 1f;
            return;
        }
        pop = ValueAnimator.ofFloat(0f, 1f);
        pop.setDuration(180);
        pop.addUpdateListener(a -> {
            popPhase = (Float) a.getAnimatedValue();
            invalidate();
        });
        pop.start();
    }

    // --- drawing -------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        if (composite == null) {
            return;
        }
        canvas.drawBitmap(composite, imageRect.left, imageRect.top, bitmapPaint);

        stroke.setPathEffect(null);
        stroke.setStrokeWidth(Math.max(1, design.dp(1)));
        stroke.setColor(design.border);
        canvas.drawRect(imageRect, stroke);

        if (regions.isEmpty()) {
            drawInvitation(canvas);
            return;
        }

        RectF r = new RectF();
        for (int i = 0; i < regions.size(); i++) {
            viewRect(regions.get(i), r);
            boolean isSelected = i == selected;
            // A dark hairline under the coloured one, so the outline reads on a
            // pale sky as well as on a dark coat.
            stroke.setColor(Design.withAlpha(Color.BLACK, 90));
            stroke.setStrokeWidth(design.dp(isSelected ? 4.5f : 3f));
            canvas.drawRect(r, stroke);
            stroke.setColor(isSelected ? design.hidden : Design.withAlpha(design.hidden, 190));
            stroke.setStrokeWidth(design.dp(isSelected ? 2.5f : 1.5f));
            canvas.drawRect(r, stroke);
            if (isSelected) {
                drawHandles(canvas, r);
            }
        }

        if (gesture == CREATE || gesture == MOVE || gesture == RESIZE) {
            viewRect(regions.get(selected), r);
            canvas.drawLine(imageRect.left, r.top, imageRect.right, r.top, guide);
            canvas.drawLine(imageRect.left, r.bottom, imageRect.right, r.bottom, guide);
            canvas.drawLine(r.left, imageRect.top, r.left, imageRect.bottom, guide);
            canvas.drawLine(r.right, imageRect.top, r.right, imageRect.bottom, guide);
        }
    }

    private void drawHandles(Canvas canvas, RectF r) {
        float grow = grabbedHandle ? design.dp(3.5f) : 0f;
        float radius = design.dp(9) + grow + (1f - popPhase) * design.dp(4);
        float[][] corners = {{r.left, r.top}, {r.right, r.top},
                {r.left, r.bottom}, {r.right, r.bottom}};
        for (float[] c : corners) {
            fill.setColor(Design.withAlpha(Color.BLACK, 70));
            canvas.drawCircle(c[0], c[1], radius + design.dp(1), fill);
            fill.setColor(design.dark ? 0xFF0F172A : 0xFFFFFFFF);
            canvas.drawCircle(c[0], c[1], radius, fill);
            stroke.setStrokeWidth(design.dp(3));
            stroke.setColor(design.hidden);
            canvas.drawCircle(c[0], c[1], radius - design.dp(1.5f), stroke);
        }
    }

    /**
     * What the empty canvas says, and shows, about how to use it: a dashed box the
     * size of a real region, and two lines on a solid card, because the photo
     * underneath is unknown and text alone would land on anything.
     */
    private void drawInvitation(Canvas canvas) {
        float side = 0.42f * Math.min(imageRect.width(), imageRect.height());
        float cx = imageRect.centerX(), cy = imageRect.centerY();
        RectF box = new RectF(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f);
        canvas.drawRoundRect(box, design.dp(10), design.dp(10), ghost);

        String first = "Drag over what to hide";
        String second = "or tap to place a box";
        hint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        float width = Math.max(hint.measureText(first), hint.measureText(second))
                + design.dp(Design.XL);
        float height = design.dp(74);
        float top = Math.min(box.bottom + design.dp(Design.LG),
                imageRect.bottom - height - design.dp(Design.SM));
        top = Math.max(top, imageRect.top + design.dp(Design.SM));
        RectF card = new RectF(cx - width / 2f, top, cx + width / 2f, top + height);
        fill.setColor(design.surface);
        canvas.drawRoundRect(card, design.dp(14), design.dp(14), fill);
        stroke.setStrokeWidth(Math.max(1, design.dp(1)));
        stroke.setColor(design.border);
        canvas.drawRoundRect(card, design.dp(14), design.dp(14), stroke);

        hint.setColor(design.ink);
        canvas.drawText(first, cx, card.top + design.dp(30), hint);
        hint.setColor(design.muted);
        hint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        canvas.drawText(second, cx, card.top + design.dp(56), hint);
    }

    /** Keeps the spoken description of the canvas in step with what is on it. */
    private void describe() {
        StringBuilder text = new StringBuilder("Photo editor. ");
        if (source == null) {
            text.append("No photo chosen yet.");
        } else if (regions.isEmpty()) {
            text.append("No hidden areas yet. Drag across the photo, or tap it, to hide a part.");
        } else {
            text.append(regions.size()).append(regions.size() == 1
                    ? " hidden area. " : " hidden areas. ");
            if (hasSelection()) {
                text.append("Area ").append(selected + 1).append(" selected, ")
                        .append(active().mode == Region.PIXELATE ? "pixelated." : "blurred.");
            } else {
                text.append("None selected.");
            }
        }
        setContentDescription(text.toString());
    }
}
