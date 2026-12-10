package com.cmein.blurfaces;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.IOException;
import java.io.InputStream;

/** Decoding a photo at a workable size, with its EXIF orientation already applied. */
final class Images {

    private Images() {
    }

    static Bitmap decode(Context ctx, Uri uri, int maxEdge) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = open(ctx, uri);
        try {
            BitmapFactory.decodeStream(in, null, bounds);
        } finally {
            in.close();
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("not a readable image: " + uri);
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxEdge);
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inMutable = true;
        Bitmap decoded;
        in = open(ctx, uri);
        try {
            decoded = BitmapFactory.decodeStream(in, null, options);
        } finally {
            in.close();
        }
        if (decoded == null) {
            throw new IOException("could not decode " + uri);
        }
        return shrinkToFit(applyOrientation(ctx, uri, decoded), maxEdge);
    }

    private static InputStream open(Context ctx, Uri uri) throws IOException {
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) {
            throw new IOException("cannot open " + uri);
        }
        return in;
    }

    private static int sampleSize(int width, int height, int maxEdge) {
        int sample = 1;
        while (width / (sample * 2) >= maxEdge || height / (sample * 2) >= maxEdge) {
            sample *= 2;
        }
        return sample;
    }

    /**
     * Phone cameras write the sensor's own orientation into EXIF and leave the
     * pixels alone. Rotating here means the region the person drew sits where they
     * drew it, in every app that opens the result.
     */
    private static Bitmap applyOrientation(Context ctx, Uri uri, Bitmap bitmap) {
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try {
            InputStream in = open(ctx, uri);
            try {
                orientation = new ExifInterface(in).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            } finally {
                in.close();
            }
        } catch (IOException | RuntimeException ignored) {
            // No EXIF, or unreadable: treat the pixels as already upright.
        }

        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.setRotate(90);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.setRotate(180);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.setRotate(270);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.setScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.setScale(1, -1);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90);
                matrix.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(270);
                matrix.postScale(-1, 1);
                break;
            default:
                return bitmap;
        }
        return replace(bitmap, Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true));
    }

    private static Bitmap shrinkToFit(Bitmap bitmap, int maxEdge) {
        int longEdge = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (longEdge <= maxEdge) {
            return bitmap;
        }
        float scale = (float) maxEdge / longEdge;
        int width = Math.max(1, Math.round(bitmap.getWidth() * scale));
        int height = Math.max(1, Math.round(bitmap.getHeight() * scale));
        return replace(bitmap, Bitmap.createScaledBitmap(bitmap, width, height, true));
    }

    private static Bitmap replace(Bitmap original, Bitmap derived) {
        if (derived != original) {
            original.recycle();
        }
        return derived;
    }
}
