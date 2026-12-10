package com.cmein.blurfaces;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The design system: one place for colour, spacing, type and the shapes of the
 * controls, so every part of the screen is built from the same pieces.
 *
 * <p>Swiss-minimal, as a privacy tool should be: a quiet background, one navy for
 * structure, one green reserved for "this part is hidden", one red reserved for
 * removing. Light and dark are designed as a pair, not inverted from each other.
 */
final class Design {

    // --- spacing, on a 4dp rhythm --------------------------------------------
    static final int XS = 4, SM = 8, MD = 12, LG = 16, XL = 24;

    // --- type scale, in sp so it follows the system text size ----------------
    static final float OVERLINE = 11.5f, CAPTION = 13f, BODY = 15f, TITLE = 19f;

    // --- corner radii --------------------------------------------------------
    private static final int CARD_RADIUS = 18, CONTROL_RADIUS = 14;

    /** Minimum touch target. Everything tappable is at least this tall. */
    static final int TOUCH = 48;

    /** The grab radius of a corner handle, comfortably past the 44dp floor. */
    static final int HANDLE_TOUCH = 52;

    final Context ctx;
    final boolean dark;

    /** Page background, the card surface above it, the sunken well, the hairline. */
    final int background, surface, surfaceSunken, border;
    /** Text: full strength, quieter, and quieter still. */
    final int ink, muted, faint;
    /** Navy for structure, green for a hidden region, red for removing. */
    final int primary, onPrimary, primaryWash, hidden, hiddenWash, danger, dangerWash;

    Design(Context ctx) {
        this.ctx = ctx;
        this.dark = (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            background = 0xFF0F172A;
            surface = 0xFF192134;
            surfaceSunken = 0xFF0A1020;
            border = 0xFF2A3449;
            ink = 0xFFF1F4F9;
            muted = 0xFFA3B0C4;
            faint = 0xFF7D8BA1;
            primary = 0xFF9DC0EC;
            onPrimary = 0xFF0F172A;
            primaryWash = 0xFF1E2B42;
            hidden = 0xFF4ADE9E;
            hiddenWash = 0xFF102A22;
            danger = 0xFFFF9D92;
            dangerWash = 0xFF2E1715;
        } else {
            background = 0xFFF4F6F9;
            surface = 0xFFFFFFFF;
            surfaceSunken = 0xFFE7EBF1;
            border = 0xFFDDE3EB;
            ink = 0xFF0F172A;
            muted = 0xFF4C5A6E;
            faint = 0xFF6D7C92;
            primary = 0xFF1E3A5F;
            onPrimary = 0xFFFFFFFF;
            primaryWash = 0xFFE7EEF7;
            hidden = 0xFF0B6B45;
            hiddenWash = 0xFFE3F4EC;
            danger = 0xFF9F2B1F;
            dangerWash = 0xFFFBE9E7;
        }
    }

    int dp(float n) {
        return Math.round(n * ctx.getResources().getDisplayMetrics().density);
    }

    /**
     * True unless the person has turned animations off system wide. The few
     * animations here are then skipped and the end state is applied directly.
     */
    boolean motionAllowed() {
        return Settings.Global.getFloat(ctx.getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
    }

    // --- text ----------------------------------------------------------------

    private TextView base(float size, int color, int weight) {
        TextView v = new TextView(ctx);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        v.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL), weight);
        v.setLineSpacing(dp(2.5f), 1f);
        return v;
    }

    /** A small all-caps label that names a section without shouting. */
    TextView overline(String text) {
        TextView v = base(OVERLINE, faint, Typeface.BOLD);
        v.setText(text.toUpperCase());
        v.setLetterSpacing(0.14f);
        return v;
    }

    TextView title(String text) {
        TextView v = base(TITLE, ink, Typeface.BOLD);
        v.setText(text);
        return v;
    }

    TextView body(String text) {
        TextView v = base(BODY, muted, Typeface.NORMAL);
        v.setText(text);
        return v;
    }

    TextView caption(String text) {
        TextView v = base(CAPTION, muted, Typeface.NORMAL);
        v.setText(text);
        return v;
    }

    /** A readout whose digits change, in a monospaced face so they do not jump. */
    TextView mono(String text) {
        TextView v = base(CAPTION, ink, Typeface.BOLD);
        v.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        v.setText(text);
        return v;
    }

    // --- shapes --------------------------------------------------------------

    GradientDrawable shape(int fill, int strokeColor, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (strokeColor != Color.TRANSPARENT) {
            g.setStroke(Math.max(1, dp(1)), strokeColor);
        }
        return g;
    }

    /** A pressed state you can see, on any surface, without moving the layout. */
    Drawable pressable(Drawable face, int tint) {
        return new RippleDrawable(ColorStateList.valueOf(withAlpha(tint, dark ? 70 : 40)),
                face, null);
    }

    static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    // --- containers ----------------------------------------------------------

    LinearLayout column() {
        LinearLayout v = new LinearLayout(ctx);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    LinearLayout row() {
        LinearLayout v = new LinearLayout(ctx);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    /** A card: the surface colour, a hairline border, generous padding. */
    LinearLayout card() {
        LinearLayout v = column();
        v.setBackground(shape(surface, border, CARD_RADIUS));
        v.setPadding(dp(LG), dp(LG), dp(LG), dp(LG));
        return v;
    }

    // --- controls ------------------------------------------------------------

    /**
     * The one filled action on the screen. Everything else is quieter, so there is
     * never a question about what the screen is for.
     */
    TextView primaryButton(String label, Runnable click) {
        return buttonFace(label, onPrimary, primary, Color.TRANSPARENT, onPrimary, click);
    }

    /** A supporting action: tinted, not filled, clearly below the primary one. */
    TextView tonalButton(String label, Runnable click) {
        return buttonFace(label, primary, primaryWash, Color.TRANSPARENT, primary, click);
    }

    /** The quietest of the three: an outline only. */
    TextView outlineButton(String label, Runnable click) {
        return buttonFace(label, ink, Color.TRANSPARENT, border, ink, click);
    }

    /** Removing a region cannot be mistaken for anything else. */
    TextView dangerButton(String label, Runnable click) {
        return buttonFace(label, danger, dangerWash, Color.TRANSPARENT, danger, click);
    }

    private TextView buttonFace(String label, int textColor, int fill, int stroke,
                                int ripple, Runnable click) {
        TextView v = base(BODY, textColor, Typeface.BOLD);
        v.setText(label);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(TOUCH));
        v.setPadding(dp(LG), dp(MD), dp(LG), dp(MD));
        v.setBackground(pressable(shape(fill, stroke, CONTROL_RADIUS), ripple));
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(w -> click.run());
        return v;
    }

    /**
     * A square icon button. Used for the nudge and size controls, which are the
     * keyboard and single-tap way to do what dragging does.
     */
    ImageView iconButton(int drawable, float rotation, String label, Runnable click) {
        ImageView v = new ImageView(ctx);
        v.setImageResource(drawable);
        v.setImageTintList(ColorStateList.valueOf(primary));
        v.setRotation(rotation);
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        v.setPadding(dp(MD), dp(MD), dp(MD), dp(MD));
        v.setBackground(pressable(shape(primaryWash, Color.TRANSPARENT, CONTROL_RADIUS), primary));
        v.setContentDescription(label);
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(w -> click.run());
        return v;
    }

    /** Disabled: visibly out of reach and genuinely not clickable. */
    void setEnabled(View v, boolean enabled) {
        v.setEnabled(enabled);
        v.setClickable(enabled);
        v.setAlpha(enabled ? 1f : 0.38f);
    }

    // --- layout helpers ------------------------------------------------------

    static LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    LinearLayout.LayoutParams fill(int topMargin) {
        LinearLayout.LayoutParams lp = fill();
        lp.topMargin = dp(topMargin);
        return lp;
    }

    /** A view that takes the leftover width of a row. */
    static LinearLayout.LayoutParams grow() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    LinearLayout.LayoutParams square(int size, int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(size), dp(size));
        lp.leftMargin = dp(leftMargin);
        return lp;
    }
}
