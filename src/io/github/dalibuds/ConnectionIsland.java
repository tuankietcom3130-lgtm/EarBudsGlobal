// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.util.Log;
import org.json.JSONException;
import org.json.JSONObject;

/** Publishes short connection hints using the Xiaomi two-sided Island template. */
final class ConnectionIsland {
    private static final int DISPLAY_SECONDS = 3;
    static final int DISPLAY_MS = DISPLAY_SECONDS * 1000;
    private static final int NOTIFICATION_ID = 10004;
    private static final String CHANNEL = "buds_connection_island_v2";
    private static final String BUSINESS = "buds_connection_island";
    private static final String PICTURE = "miui.focus.pic_buds_connection";

    static boolean post(Context context, BluetoothDevice device, EarbudAdapter adapter, boolean connected) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return false;
            if (!manager.areNotificationsEnabled()) {
                FastConnectPopup.recordStage(context, "Connection Island blocked: Xiaomi Bluetooth notifications disabled");
                return false;
            }
            String name = device.getAlias();
            if (name == null || name.trim().isEmpty()) name = device.getName();
            if (name == null || name.trim().isEmpty()) name = adapter.displayName();
            String status = connected ? "Đã kết nối" : "Đã ngắt kết nối";

            Bundle artwork = BudsStateProvider.call(context, "connectionArtwork", null);
            Icon icon = artwork == null ? null : artwork.getParcelable("icon", Icon.class);
            if (icon == null) icon = Icon.createWithResource(context, android.R.drawable.stat_sys_data_bluetooth);

            NotificationChannel channel = new NotificationChannel(CHANNEL, "Trạng thái kết nối tai nghe",
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
            NotificationChannel activeChannel = manager.getNotificationChannel(CHANNEL);
            if (activeChannel == null || activeChannel.getImportance() < NotificationManager.IMPORTANCE_HIGH) {
                FastConnectPopup.recordStage(context, "Connection Island channel importance="
                        + (activeChannel == null ? "missing" : activeChannel.getImportance()));
                if (activeChannel == null || activeChannel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                    return false;
                }
            }

            Notification notification = new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentTitle(name).setContentText(status).setShowWhen(false)
                    .setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true)
                    .setTimeoutAfter(DISPLAY_MS + 2000L)
                    .build();
            notification.extras.putAll(extras(name, status, icon));
            String tag = "BudsConnection:" + device.getAddress();
            // Replacing a still-visible connect hint must start a fresh disconnect animation.
            manager.cancel(tag, NOTIFICATION_ID);
            manager.notify(tag, NOTIFICATION_ID, notification);
            return true;
        } catch (JSONException | RuntimeException error) {
            Log.w(FocusCard.TAG, "Connection Island publication failed", error);
            FastConnectPopup.recordStage(context, "Connection Island failed: " + error.getClass().getSimpleName());
            return false;
        }
    }

    private static Bundle extras(String name, String status, Icon icon) throws JSONException {
        // The param_v2 Island schema follows HyperIsland's ImageTextWithButtonsRenderer
        // and HyperIsland Kit's setBigIslandInfo(left, centerText) and setSmallIsland().
        JSONObject picture = new JSONObject().put("type", 1).put("pic", PICTURE);
        JSONObject left = new JSONObject().put("type", 1).put("picInfo", picture)
                .put("textInfo", new JSONObject().put("title", name));
        JSONObject large = new JSONObject().put("imageTextInfoLeft", left)
                .put("textInfo", new JSONObject().put("title", status));
        JSONObject island = new JSONObject().put("islandProperty", 1)
                .put("islandPriority", 2).put("islandTimeout", DISPLAY_SECONDS)
                // Xiaomi treats this as a request to hide the capsule, independent of its timeout.
                .put("dismissIsland", false)
                .put("smallIslandArea", new JSONObject().put("picInfo", picture))
                .put("bigIslandArea", large);
        JSONObject parameters = new JSONObject().put("protocol", 3)
                .put("business", BUSINESS).put("ticker", name)
                .put("updatable", false).put("enableFloat", true)
                .put("islandFirstFloat", false).put("isShowNotification", false)
                .put("iconTextInfo", new JSONObject().put("title", name).put("content", status)
                        .put("animIconInfo", new JSONObject().put("type", 0).put("src", PICTURE)))
                .put("param_island", island);
        Bundle pictures = new Bundle();
        pictures.putParcelable(PICTURE, icon);
        Bundle extras = new Bundle();
        extras.putBundle("miui.focus.pics", pictures);
        extras.putString("miui.focus.param", new JSONObject().put("param_v2", parameters).toString());
        return extras;
    }
}
