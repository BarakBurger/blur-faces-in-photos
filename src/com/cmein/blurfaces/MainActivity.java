package com.cmein.blurfaces;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The one screen: a photo, the regions drawn over it, and the controls under it.
 *
 * <p>Every view is built in code against {@link Design}, so there is one place
 * where colour, spacing and the shape of a control are decided, and no XML layout
 * drifting away from it. On a wide screen the photo and the controls sit side by
 * side instead of stacked.
 */
public class MainActivity extends Activity implements EditorView.Listener {

    private static final String TAG = "BlurFaces";
    private static final int REQUEST_PICK = 21, REQUEST_SAVE_COPY = 22;

    /**
     * The long edge the photo is worked and saved at. Big enough that a face is
     * still a face, small enough that an ARGB_8888 copy of it does not run a cheap
     * phone out of heap while a second copy is being encoded.
     */
    private static final int WORKING_EDGE = 3072;

    private static final int UNDO_LIMIT = 30;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newSingleThreadExecutor();
    private final Deque<List<Region>> undoStack = new ArrayDeque<List<Region>>();

    private Design design;
    private EditorView editor;
    private FrameLayout stage;
    private View emptyState, controls;
    private TextView areaLabel, strengthValue, blurTab, pixelateTab, exportButton,
            undoButton, removeButton, pickButton, hintLine;
    private SeekBar strength;
    private final List<View> regionControls = new ArrayList<View>();

    private File savedCopy;
    private boolean exporting;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        design = new Design(this);
        buildUi(null);
    }

    /**
     * Android 16 draws apps that target 36 edge to edge and ignores the status bar
     * colour, so the insets are applied as padding here and the bar icons are asked
     * to match the theme rather than being painted over.
     */
    private void applyBars(final View root) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController bars = getWindow().getInsetsController();
            if (bars != null) {
                int light = design.dark ? 0
                        : WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                bars.setSystemBarsAppearance(light,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bar = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bar.left, bar.top, bar.right, bar.bottom);
                return insets;
            });
        } else if (!design.dark) {
            root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    // --- the screen ----------------------------------------------------------

    /** Builds the whole tree. Called again on a rotation or a theme change. */
    private void buildUi(Bitmap keepPhoto) {
        design = new Design(this);
        List<Region> keepRegions = editor != null ? editor.snapshot() : null;
        regionControls.clear();

        LinearLayout root = design.column();
        root.setBackgroundColor(design.background);
        root.setFitsSystemWindows(false);
        applyBars(root);

        boolean wide = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;

        LinearLayout body = wide ? design.row() : design.column();
        root.addView(header(), Design.fill());
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        editor = new EditorView(this, design);
        editor.setListener(this);
        stage = new FrameLayout(this);
        stage.setBackground(design.shape(design.surfaceSunken, design.border, 18));
        stage.setPadding(design.dp(Design.SM), design.dp(Design.SM),
                design.dp(Design.SM), design.dp(Design.SM));
        stage.addView(editor, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stage.addView(buildEmptyState(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stage.setMinimumHeight(design.dp(180));

        ScrollView panel = new ScrollView(this);
        panel.setClipToPadding(false);
        panel.addView(buildControls(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (wide) {
            LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f);
            stageParams.setMargins(design.dp(Design.LG), 0, design.dp(Design.SM),
                    design.dp(Design.LG));
            body.addView(stage, stageParams);
            LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            panelParams.setMargins(0, 0, design.dp(Design.LG), design.dp(Design.LG));
            body.addView(panel, panelParams);
        } else {
            LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            stageParams.setMargins(design.dp(Design.LG), 0,
                    design.dp(Design.LG), design.dp(Design.MD));
            body.addView(stage, stageParams);
            LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            panelParams.setMargins(design.dp(Design.LG), 0,
                    design.dp(Design.LG), design.dp(Design.LG));
            body.addView(panel, panelParams);
        }

        setContentView(root);
        if (keepPhoto != null) {
            editor.setPhoto(keepPhoto);
            if (keepRegions != null) {
                editor.restore(keepRegions);
            }
        }
        updateControls();
    }

    private View header() {
        LinearLayout row = design.row();
        row.setPadding(design.dp(Design.LG), design.dp(Design.MD),
                design.dp(Design.LG), design.dp(Design.MD));

        LinearLayout titles = design.column();
        titles.addView(design.title("Free Photo Blur"));
        TextView sub = design.caption("Nothing leaves this phone until you share it");
        titles.addView(sub);
        row.addView(titles, Design.grow());

        pickButton = design.outlineButton("Photo", this::pickPhoto);
        pickButton.setContentDescription("Choose a photo");
        row.addView(pickButton);
        return row;
    }

    private View buildEmptyState() {
        LinearLayout box = design.column();
        box.setGravity(Gravity.CENTER);
        box.setPadding(design.dp(Design.XL), design.dp(Design.XL),
                design.dp(Design.XL), design.dp(Design.XL));

        TextView lead = design.title("Hide part of a photo");
        lead.setGravity(Gravity.CENTER);
        box.addView(lead);

        TextView explain = design.body("A face, a name, a house number, a bank balance, "
                + "a licence plate. Drag a box over it, then save or share a flat copy "
                + "with those pixels gone.");
        explain.setGravity(Gravity.CENTER);
        box.addView(explain, design.fill(Design.MD));

        LinearLayout.LayoutParams wide = Design.fill();
        wide.topMargin = design.dp(Design.XL);
        box.addView(design.primaryButton("Choose a photo", this::pickPhoto), wide);
        emptyState = box;
        return box;
    }

    private View buildControls() {
        LinearLayout card = design.card();

        LinearLayout top = design.row();
        areaLabel = design.overline("New area");
        top.addView(areaLabel, Design.grow());
        strengthValue = design.mono("65%");
        top.addView(strengthValue);
        card.addView(top, Design.fill());

        LinearLayout tabs = design.row();
        blurTab = tab("Blur", Region.BLUR);
        pixelateTab = tab("Pixelate", Region.PIXELATE);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tabs.addView(blurTab, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.leftMargin = design.dp(Design.SM);
        tabs.addView(pixelateTab, half2);
        card.addView(tabs, design.fill(Design.MD));

        strength = new SeekBar(this);
        strength.setMax(100);
        strength.setProgress(65);
        strength.setMinimumHeight(design.dp(Design.TOUCH));
        strength.setPadding(design.dp(Design.SM), design.dp(Design.MD),
                design.dp(Design.SM), design.dp(Design.MD));
        strength.setContentDescription("Strength");
        strength.setProgressTintList(ColorStateList.valueOf(design.primary));
        strength.setThumbTintList(ColorStateList.valueOf(design.primary));
        strength.setProgressBackgroundTintList(ColorStateList.valueOf(design.border));
        strength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean first = true;

            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                strengthValue.setText(value + "%");
                if (fromUser) {
                    editor.setStrength(value / 100f, first);
                    first = false;
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                first = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                first = true;
            }
        });
        card.addView(strength, design.fill(Design.SM));

        card.addView(nudgeRow(), design.fill(Design.MD));

        LinearLayout actions = design.row();
        undoButton = design.tonalButton("Undo", this::undo);
        removeButton = design.dangerButton("Remove", () -> editor.removeSelected());
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        right.leftMargin = design.dp(Design.SM);
        actions.addView(undoButton, left);
        actions.addView(removeButton, right);
        card.addView(actions, design.fill(Design.MD));

        exportButton = design.primaryButton("Save or share", this::export);
        card.addView(exportButton, design.fill(Design.MD));

        hintLine = design.caption("The copy you save is a new flat JPEG. "
                + "The hidden pixels are not in it, and neither is the original's "
                + "location or camera data.");
        card.addView(hintLine, design.fill(Design.MD));

        controls = card;
        return card;
    }

    /** One half of the blur / pixelate pair. Filled when it is the live one. */
    private TextView tab(final String label, final int mode) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, Design.BODY);
        v.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL), Typeface.BOLD);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(design.dp(Design.TOUCH));
        v.setPadding(design.dp(Design.MD), design.dp(Design.MD),
                design.dp(Design.MD), design.dp(Design.MD));
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(w -> {
            editor.setMode(mode);
            updateControls();
        });
        return v;
    }

    /**
     * The way to place and size an area without dragging it: four nudges and two
     * size steps. Dragging is the quick way, not the only way.
     */
    private View nudgeRow() {
        LinearLayout row = design.row();
        int size = 44;
        row.addView(design.iconButton(R.drawable.ic_arrow, 180f, "Move left",
                () -> editor.nudgeSelected(-1, 0)), design.square(size, 0));
        row.addView(design.iconButton(R.drawable.ic_arrow, 270f, "Move up",
                () -> editor.nudgeSelected(0, -1)), design.square(size, Design.XS));
        row.addView(design.iconButton(R.drawable.ic_arrow, 90f, "Move down",
                () -> editor.nudgeSelected(0, 1)), design.square(size, Design.XS));
        row.addView(design.iconButton(R.drawable.ic_arrow, 0f, "Move right",
                () -> editor.nudgeSelected(1, 0)), design.square(size, Design.XS));
        View spacer = new View(this);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        row.addView(design.iconButton(R.drawable.ic_minus, 0f, "Smaller",
                () -> editor.scaleSelected(0.85f)), design.square(size, Design.XS));
        row.addView(design.iconButton(R.drawable.ic_plus, 0f, "Bigger",
                () -> editor.scaleSelected(1.18f)), design.square(size, Design.XS));
        for (int i = 0; i < row.getChildCount(); i++) {
            if (row.getChildAt(i) != spacer) {
                regionControls.add(row.getChildAt(i));
            }
        }
        return row;
    }

    /** Everything that depends on what is on the canvas, in one place. */
    private void updateControls() {
        boolean hasPhoto = editor.hasPhoto();
        emptyState.setVisibility(hasPhoto ? View.GONE : View.VISIBLE);
        editor.setVisibility(hasPhoto ? View.VISIBLE : View.INVISIBLE);
        controls.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
        pickButton.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);
        if (!hasPhoto) {
            return;
        }

        boolean selected = editor.hasSelection();
        areaLabel.setText(selected ? "SELECTED AREA" : "NEXT AREA");
        int live = editor.currentMode();
        paintTab(blurTab, live == Region.BLUR);
        paintTab(pixelateTab, live == Region.PIXELATE);

        int value = Math.round(editor.currentStrength() * 100f);
        if (strength.getProgress() != value) {
            strength.setProgress(value);
        }
        strengthValue.setText(value + "%");

        design.setEnabled(removeButton, selected);
        design.setEnabled(undoButton, !undoStack.isEmpty());
        for (View v : regionControls) {
            design.setEnabled(v, selected);
        }
        design.setEnabled(exportButton, !exporting);
        exportButton.setText(exporting ? "Saving..." : "Save or share");
        hintLine.setText(editor.regionCount() == 0
                ? "Drag across a face, a name, a house number or a plate. "
                + "Tap the photo to place a box without dragging."
                : "The copy you save is a new flat JPEG. The hidden pixels are not in "
                + "it, and neither is the original's location or camera data.");
    }

    private void paintTab(TextView tab, boolean on) {
        tab.setTextColor(on ? design.onPrimary : design.ink);
        tab.setBackground(design.pressable(design.shape(
                on ? design.primary : Color.TRANSPARENT,
                on ? Color.TRANSPARENT : design.border, 14),
                on ? design.onPrimary : design.ink));
        tab.setSelected(on);
    }

    // --- the editor's callbacks ---------------------------------------------

    @Override
    public void onBeforeChange() {
        undoStack.push(editor.snapshot());
        while (undoStack.size() > UNDO_LIMIT) {
            undoStack.removeLast();
        }
    }

    @Override
    public void onEditorChanged() {
        updateControls();
    }

    private void undo() {
        if (undoStack.isEmpty()) {
            return;
        }
        editor.restore(undoStack.pop());
        updateControls();
    }

    // --- choosing a photo ----------------------------------------------------

    /**
     * The system photo picker on 33 and up, the document picker below it. Both hand
     * back one photo and neither needs a permission, so the app asks for none.
     */
    private void pickPhoto() {
        Intent intent;
        if (Build.VERSION.SDK_INT >= 33) {
            intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
            intent.setType("image/*");
        } else {
            intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
        }
        try {
            startActivityForResult(intent, REQUEST_PICK);
        } catch (ActivityNotFoundException e) {
            toast("No photo picker on this device.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        if (requestCode == REQUEST_PICK) {
            Uri photo = firstPhotoIn(data);
            if (photo != null) {
                loadPhoto(photo);
            }
        } else if (requestCode == REQUEST_SAVE_COPY && data.getData() != null) {
            writeCopyTo(data.getData());
        }
    }

    /**
     * One photo was asked for, but a picker is free to answer with a clip of one
     * item instead of a plain data URI, and some do. Take whichever arrived.
     */
    private Uri firstPhotoIn(Intent data) {
        if (data.getData() != null) {
            return data.getData();
        }
        ClipData clip = data.getClipData();
        return clip != null && clip.getItemCount() > 0 ? clip.getItemAt(0).getUri() : null;
    }

    private void loadPhoto(final Uri uri) {
        workers.execute(() -> {
            try {
                final Bitmap bitmap = Images.decode(MainActivity.this, uri, WORKING_EDGE);
                ui.post(() -> {
                    undoStack.clear();
                    editor.setPhoto(bitmap);
                    updateControls();
                });
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "cannot load " + uri, e);
                ui.post(() -> toast("That photo could not be opened."));
            }
        });
    }

    // --- saving and sharing --------------------------------------------------

    /**
     * Flattens the regions into a copy of the working bitmap and writes a JPEG.
     * This is the only output: there is no layer to peel off afterwards, because
     * the pixels under each region were averaged away before the file was encoded.
     */
    private void export() {
        if (exporting || !editor.hasPhoto()) {
            return;
        }
        if (editor.regionCount() == 0) {
            toast("Drag a box over the part you want hidden first.");
            return;
        }
        exporting = true;
        updateControls();
        final Bitmap photo = editor.photo();
        final List<Region> regions = editor.snapshot();
        workers.execute(() -> {
            Bitmap flat = null;
            try {
                flat = photo.copy(Bitmap.Config.ARGB_8888, true);
                Blur.applyAll(flat, regions);
                final File file = new File(FilesProvider.dir(MainActivity.this),
                        "blurred-" + System.currentTimeMillis() + ".jpg");
                OutputStream out = new FileOutputStream(file);
                try {
                    if (!flat.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                        throw new IOException("the image could not be encoded");
                    }
                    out.flush();
                } finally {
                    out.close();
                }
                ui.post(() -> {
                    exporting = false;
                    updateControls();
                    offer(file);
                });
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                Log.e(TAG, "export failed", e);
                ui.post(() -> {
                    exporting = false;
                    updateControls();
                    toast("Could not save the copy: " + e.getMessage());
                });
            } finally {
                if (flat != null) {
                    flat.recycle();
                }
            }
        });
    }

    private void offer(final File file) {
        new AlertDialog.Builder(this)
                .setTitle("Blurred copy ready")
                .setMessage(file.getName() + ", " + (file.length() / 1024) + " KB.\n\n"
                        + "The hidden areas are part of the image now. Nothing in this "
                        + "file can be turned back.")
                .setPositiveButton("Share", (d, w) -> share(file))
                .setNeutralButton("Save a copy", (d, w) -> saveCopy(file))
                .setNegativeButton("Later", null)
                .show();
    }

    private void share(File file) {
        Uri uri = FilesProvider.uriFor(file);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("image/jpeg");
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newRawUri(file.getName(), uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, "Share the blurred photo"));
        } catch (ActivityNotFoundException e) {
            toast("Nothing here can share a photo.");
        }
    }

    /**
     * Saving goes through the system's create-document picker, so the file lands
     * wherever the person chooses and the app never asks for storage access.
     */
    private void saveCopy(File file) {
        savedCopy = file;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/jpeg");
        intent.putExtra(Intent.EXTRA_TITLE, file.getName());
        try {
            startActivityForResult(intent, REQUEST_SAVE_COPY);
        } catch (ActivityNotFoundException e) {
            toast("No file manager available to save with.");
        }
    }

    private void writeCopyTo(final Uri destination) {
        final File file = savedCopy;
        if (file == null) {
            return;
        }
        workers.execute(() -> {
            try {
                InputStream in = new FileInputStream(file);
                try {
                    OutputStream out = getContentResolver().openOutputStream(destination);
                    if (out == null) {
                        throw new IOException("cannot write to " + destination);
                    }
                    try {
                        byte[] buffer = new byte[16 * 1024];
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            out.write(buffer, 0, read);
                        }
                        out.flush();
                    } finally {
                        out.close();
                    }
                } finally {
                    in.close();
                }
                ui.post(() -> toast("Saved"));
            } catch (IOException e) {
                Log.e(TAG, "save failed", e);
                ui.post(() -> toast("Could not save: " + e.getMessage()));
            }
        });
    }

    // --- lifecycle -----------------------------------------------------------

    /**
     * The activity handles rotation and the light/dark switch itself, so the photo
     * and the regions survive both instead of being decoded again.
     */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        buildUi(editor != null && editor.hasPhoto() ? editor.photo() : null);
    }

    @Override
    protected void onDestroy() {
        workers.shutdownNow();
        super.onDestroy();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}
