// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.Activity;
import android.app.PendingIntent;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import java.util.Collections;
import java.util.List;

/** A local panel for the device and connection that published the tapped Focus card. */
public final class FocusPopupActivity extends Activity {
    private static final int[] MODE_VALUES = {2, 1, 0};
    private static final long REFRESH_INTERVAL_MS = 6000;
    private static final long COMMAND_TIMEOUT_MS = 7000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PuddingPopupContent content;
    private final Runnable refreshBattery = this::requestBattery;
    private final Runnable expireCommand = this::commandTimedOut;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) { refresh(); }
    };

    private Bundle state;
    private boolean observing;
    private int pendingMode = -1;
    private long pendingAt;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setFinishOnTouchOutside(true);
        content = new PuddingPopupContent(this,
                index -> selectMode(MODE_VALUES[index]), this::openSettings, this::finish);
        setContentView(content.view());

        Window window = getWindow();
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = Math.min(dp(content.isLandscape() ? 620 : 420),
                getResources().getDisplayMetrics().widthPixels - dp(32));
        params.y = dp(14);
        window.setAttributes(params);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        pendingMode = -1;
        handler.removeCallbacks(expireCommand);
        setStatus("");
        refresh();
        handler.removeCallbacks(refreshBattery);
        handler.post(refreshBattery);
    }

    @Override protected void onStart() {
        super.onStart();
        getContentResolver().registerContentObserver(BudsStateProvider.URI, false, observer);
        observing = true;
        refresh();
        handler.removeCallbacks(refreshBattery);
        handler.post(refreshBattery);
    }

    @Override protected void onStop() {
        handler.removeCallbacks(refreshBattery);
        handler.removeCallbacks(expireCommand);
        pendingMode = -1;
        if (observing) {
            getContentResolver().unregisterContentObserver(observer);
            observing = false;
        }
        super.onStop();
    }

    private void refresh() {
        Intent launch = getIntent();
        long session = launch.getLongExtra("session", -1);
        String address = launch.getStringExtra("address");
        Bundle current = BudsStateProvider.call(this, "readPopup", BudsStateProvider.target(address));
        state = current != null && session >= 0 && session == current.getLong("session", -2)
                && address != null && address.equalsIgnoreCase(current.getString("address")) ? current : null;
        if (state == null) {
            pendingMode = -1;
            handler.removeCallbacks(expireCommand);
            setStatus("Tai nghe đã ngắt kết nối.");
        } else if (pendingMode >= 0 && state.getLong("ancResultAt") >= pendingAt) {
            boolean confirmed = state.getInt("mode", -1) == pendingMode;
            pendingMode = -1;
            handler.removeCallbacks(expireCommand);
            setStatus(confirmed ? "" : "Tai nghe chưa xác nhận chế độ.");
        }
        render();
    }

    private void render() {
        List<?> display = state == null ? Collections.emptyList() : MiLinkBattery.merge(
                Collections.emptyList(), state.getIntArray("battery"),
                SystemClock.elapsedRealtime() - state.getLong("batteryAt"), state.getIntArray("batteryRetained"));
        int confirmed = state == null ? -1 : state.getInt("mode", -1);
        int selectedIndex = -1;
        for (int i = 0; i < MODE_VALUES.length; i++) {
            if (confirmed == MODE_VALUES[i]) selectedIndex = i;
        }
        content.render(display, selectedIndex, state != null, pendingMode < 0);
    }

    private void requestBattery() {
        if (state != null && pendingMode < 0) {
            send(state.getParcelable("batteryRequest", PendingIntent.class));
        }
        if (observing) handler.postDelayed(refreshBattery, REFRESH_INTERVAL_MS);
    }

    private void selectMode(int mode) {
        if (state == null || pendingMode >= 0 || mode == state.getInt("mode", -1)) return;
        PendingIntent[] actions = state.getParcelableArray("actions", PendingIntent.class);
        pendingAt = SystemClock.elapsedRealtime();
        if (actions == null || actions.length != 4 || !send(actions[mode + 1])) {
            setStatus("Không gửi được lệnh đến tai nghe.");
            return;
        }
        pendingMode = mode;
        setStatus("Đang đổi chế độ…");
        render();
        handler.postDelayed(expireCommand, COMMAND_TIMEOUT_MS);
    }

    private void commandTimedOut() {
        pendingMode = -1;
        setStatus("Tai nghe chưa phản hồi.");
        render();
    }

    private boolean send(PendingIntent action) {
        if (action == null || !FastConnectPopup.PACKAGE.equals(action.getCreatorPackage())) return false;
        try {
            action.send();
            return true;
        } catch (PendingIntent.CanceledException | RuntimeException error) {
            Log.w(FocusCard.TAG, "Focus popup action failed", error);
            return false;
        }
    }

    private void openSettings() {
        if (state == null) return;
        try {
            BluetoothDevice device = state.getParcelable("device", BluetoothDevice.class);
            Intent settings = device == null ? null : SettingsRows.nativeSettingsIntent(device);
            if (settings != null) {
                settings.setAction("miui.bluetooth.action.HEADSET_SETTINGS_PLUGIN");
                startActivity(settings);
                finish();
                return;
            }
        } catch (RuntimeException error) {
            Log.w(FocusCard.TAG, "Focus popup could not open Bluetooth settings", error);
        }
        if (send(state.getParcelable("settings", PendingIntent.class))) {
            finish();
        } else {
            setStatus("Không mở được cài đặt tai nghe.");
        }
    }

    private void setStatus(String text) {
        content.setStatus(text);
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
