// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

/** Caches the model-specific hero that Xiaomi's Settings plugin has actually rendered. */
final class SettingsArtwork implements Application.ActivityLifecycleCallbacks {
    private static final String PAGE = "com.android.settings.bluetooth.MiuiHeadsetActivityPlugin";
    static final int MAX_BYTES = 350_000;

    @Override public void onActivityResumed(Activity activity) {
        Intent intent = activity.getIntent();
        if (intent == null || intent.getComponent() == null
                || !PAGE.equals(intent.getComponent().getClassName())) return;
        String address = intent.getStringExtra("bluetoothaddress");
        if (!android.bluetooth.BluetoothAdapter.checkBluetoothAddress(address)) return;
        String support = intent.getStringExtra("MIUI_HEADSET_SUPPORT");
        if (support == null || !support.split(",", 2)[0].matches("(?i)01013A01|020101005A")) return;
        View root = activity.getWindow().getDecorView();
        root.postDelayed(() -> capture(activity, root, address, true), 800);
    }

    private static void capture(Activity activity, View root, String address, boolean retry) {
        if (activity.isFinishing() || !root.isShown() || !root.hasWindowFocus()) return;
        ImageView hero = findHero(root, (int) (110 * root.getResources().getDisplayMetrics().density), null);
        if (hero == null) {
            if (retry) root.postDelayed(() -> capture(activity, root, address, false), 1400);
            return;
        }
        Drawable drawable = hero.getDrawable();
        if (drawable == null) return;
        Rect previous = new Rect(drawable.getBounds());
        int width = drawable.getIntrinsicWidth();
        int height = drawable.getIntrinsicHeight();
        if (width <= 0 || height <= 0) return;
        float scale = 240f / Math.max(width, height);
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            if (drawable instanceof android.graphics.drawable.BitmapDrawable
                    && ((android.graphics.drawable.BitmapDrawable) drawable).getBitmap().getConfig()
                            == Bitmap.Config.HARDWARE) {
                Bitmap software = ((android.graphics.drawable.BitmapDrawable) drawable).getBitmap()
                        .copy(Bitmap.Config.ARGB_8888, false);
                if (software == null) throw new IllegalStateException("Artwork unavailable");
                try {
                    canvas.drawBitmap(software, null, new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight()),
                            new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                } finally {
                    software.recycle();
                }
            } else {
                drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                drawable.draw(canvas);
            }
        } catch (RuntimeException error) {
            bitmap.recycle();
            if (retry) root.postDelayed(() -> capture(activity, root, address, false), 1400);
            return;
        } finally {
            drawable.setBounds(previous);
        }
        boolean visible = false;
        for (int y = 0; y < bitmap.getHeight() && !visible; y += 4) {
            for (int x = 0; x < bitmap.getWidth(); x += 4) {
                if ((bitmap.getPixel(x, y) >>> 24) > 32) {
                    visible = true;
                    break;
                }
            }
        }
        if (!visible) {
            bitmap.recycle();
            if (retry) root.postDelayed(() -> capture(activity, root, address, false), 1400);
            return;
        }
        final android.content.Context context = activity.getApplicationContext();
        java.util.concurrent.ForkJoinPool.commonPool().execute(() -> {
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes) || bytes.size() > MAX_BYTES) return;
                Bundle args = BudsStateProvider.target(address);
                args.putByteArray("artwork", bytes.toByteArray());
                BudsStateProvider.call(context, "saveArtwork", args);
            } finally {
                bitmap.recycle();
            }
        });
    }

    private static ImageView findHero(View view, int minimum, ImageView best) {
        if (!view.isShown()) return best;
        if (view instanceof ImageView && view.getWidth() >= minimum && view.getHeight() >= minimum) {
            ImageView image = (ImageView) view;
            Drawable drawable = image.getDrawable();
            if (drawable != null && drawable.getIntrinsicWidth() >= 96
                    && drawable.getIntrinsicHeight() >= 96
                    && score(image) > score(best)) best = image;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                best = findHero(group.getChildAt(i), minimum, best);
            }
        }
        return best;
    }

    private static int score(ImageView image) {
        if (image == null) return -1;
        String name = "";
        if (image.getId() != View.NO_ID) {
            try {
                name = image.getResources().getResourceEntryName(image.getId()).toLowerCase(Locale.ROOT);
            } catch (android.content.res.Resources.NotFoundException ignored) {
                // Plugin resources can use their own ID table.
            }
        }
        int named = name.contains("headset") || name.contains("device") || name.contains("earphone") ? 1_000_000 : 0;
        return named + Math.min(image.getWidth(), image.getHeight()) * 100 - Math.abs(image.getWidth() - image.getHeight());
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) {}
}
