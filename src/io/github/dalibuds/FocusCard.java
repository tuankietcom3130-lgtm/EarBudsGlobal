// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.UserHandle;
import android.util.Log;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Focus publication through the Xiaomi Bluetooth host, as in OppoPods. */
final class FocusCard {
    static final String TAG = "DaliBudsSurfaces";
    private static final int ID = 10003;
    private static final String TITLE = "REDMI Buds 8 Lite";
    private static final String PICTURE = "key_headset";

    static PendingIntent settings(Context context, BluetoothDevice device) {
        Intent intent = SettingsRows.nativeSettingsIntent(device);
        if (intent == null) return null;
        intent.setIdentifier(device.getAddress()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(context, 31, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent popup(Context context, BluetoothDevice device) {
        Bundle request = new Bundle();
        request.putString("address", device.getAddress());
        Bundle result = BudsStateProvider.call(context, "focusPopup", request);
        PendingIntent panel = result == null ? null : result.getParcelable("panel", PendingIntent.class);
        return panel != null ? panel : settings(context, device);
    }

    static void post(Context context, BluetoothDevice device, EarbudConnection.BatteryLevels levels,
            PendingIntent cycle) {
        if (levels == null || !levels.hasReadings()) return;
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            String tag = "BTHeadset" + device.getAddress();
            NotificationChannel channel = new NotificationChannel(tag, TITLE,
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setSound(null, null);
            manager.createNotificationChannel(channel);

            Bundle info = new Bundle();
            info.putParcelable("Device", device);
            Intent disconnect = new Intent("com.android.bluetooth.headset.notification")
                    .setPackage(FastConnectPopup.PACKAGE).setIdentifier(tag)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra("btData", info).putExtra("disconnect", "1");
            Notification.Action anc = action(context, android.R.drawable.ic_lock_silent_mode,
                    "Đổi chống ồn", cycle);
            Notification.Action unlink = action(context, android.R.drawable.ic_delete, "Ngắt kết nối",
                    PendingIntent.getBroadcast(context, 32, disconnect, PendingIntent.FLAG_IMMUTABLE
                            | PendingIntent.FLAG_UPDATE_CURRENT));

            EarbudConnection.BatteryLevels displayed = FastConnectPopup.withRetainedCase(context, device, levels);
            String description = "T " + percent(displayed.left) + " · P " + percent(displayed.right)
                    + " · Hộp " + percent(displayed.box);
            Icon picture = picture(context);
            Notification.Builder builder = new Notification.Builder(context, tag)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentTitle(TITLE).setContentText(description).setShowWhen(false)
                    .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true)
                    .setContentIntent(popup(context, device))
                    .addExtras(extras(description, picture, anc, unlink));
            Notification notification = builder.build();
            try {
                manager.notifyAsUser(tag, ID, notification, UserHandle.ALL);
            } catch (SecurityException denied) {
                manager.notify(tag, ID, notification);
            }
            Log.i(TAG, "Focus posted for 01013A01");
        } catch (JSONException | RuntimeException error) {
            Log.w(TAG, "Focus publication failed", error);
        }
    }

    static void cancel(Context context, BluetoothDevice device) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        String tag = "BTHeadset" + device.getAddress();
        try {
            manager.cancelAsUser(tag, ID, UserHandle.ALL);
        } catch (SecurityException denied) {
            manager.cancel(tag, ID);
        }
    }

    private static Notification.Action action(Context context, int image, String label,
            PendingIntent intent) {
        return new Notification.Action.Builder(Icon.createWithResource(context, image), label, intent).build();
    }

    private static Bundle extras(String text, Icon picture, Notification.Action anc,
            Notification.Action unlink) throws JSONException {
        Bundle extras = new Bundle();
        final String ancKey = "key_anc_cycle";
        final String disconnectKey = "key_disconnect";
        Bundle actions = new Bundle();
        actions.putParcelable(ancKey, anc);
        actions.putParcelable(disconnectKey, unlink);
        extras.putBundle("miui.focus.actions", actions);

        JSONObject summary = new JSONObject().put("title", TITLE).put("content", text);
        JSONObject layout = new JSONObject().put("type", 2).put("title", TITLE).put("content", text);
        JSONObject parameters = new JSONObject().put("protocol", 1).put("enableFloat", false)
                .put("updatable", true).put("isShowNotification", true)
                .put("ticker", TITLE).put("baseInfo", layout)
                .put("aodTitle", text);
        if (picture != null) {
            Bundle pictures = new Bundle();
            pictures.putParcelable(PICTURE, picture);
            extras.putBundle("miui.focus.pics", pictures);
            summary.put("animIconInfo", new JSONObject().put("type", 0).put("src", PICTURE));
            parameters.put("aodPic", PICTURE);
        }
        JSONArray buttons = new JSONArray()
                .put(new JSONObject().put("type", 2).put("action", ancKey).put("actionTitle", anc.title))
                .put(new JSONObject().put("type", 2).put("action", disconnectKey).put("actionTitle", unlink.title));
        parameters.put("iconTextInfo", summary).put("textButton", buttons);
        extras.putString("miui.focus.param", new JSONObject().put("param_v2", parameters).toString());
        return extras;
    }

    private static Icon picture(Context context) {
        File root = new File(context.createDeviceProtectedStorageContext().getFilesDir(), "fc_resources");
        return picture(root, false, 0);
    }

    private static Icon picture(File file, boolean modelDirectory, int depth) {
        if (depth > 5) return null;
        String name = file.getName().toLowerCase(java.util.Locale.ROOT);
        boolean matching = modelDirectory || name.contains("01013a01");
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) return null;
            for (File child : children) {
                Icon icon = picture(child, matching, depth + 1);
                if (icon != null) return icon;
            }
        } else if (matching && (name.contains("box") || name.contains("case"))
                && (name.endsWith(".png") || name.endsWith(".webp"))) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
            if (bitmap != null) return Icon.createWithBitmap(bitmap);
        }
        return null;
    }

    private static String percent(int value) {
        return value < 0 ? "–" : (value & 127) + "%";
    }
}
