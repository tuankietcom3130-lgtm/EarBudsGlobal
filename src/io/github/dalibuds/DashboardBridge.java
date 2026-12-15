// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.net.Uri;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class DashboardBridge {
    private static final ScheduledExecutorService DEADLINE = Executors.newSingleThreadScheduledExecutor();

    public static Uri stateUri() { return BudsStateProvider.URI; }

    public static Bundle options(Context context) {
        return BudsStateProvider.call(context, "options", null);
    }

    public static boolean setOption(Context context, String key, boolean enabled) {
        Bundle args = new Bundle();
        args.putString("key", key);
        args.putBoolean("enabled", enabled);
        return BudsStateProvider.call(context, "setOption", args) != null;
    }

    public static void resetReady(Context context, String scope) {
        Bundle args = new Bundle();
        args.putString("scope", scope);
        BudsStateProvider.call(context, "resetReady", args);
    }

    public static Bundle dashboard(Context context) {
        return BudsStateProvider.call(context, "dashboard", null);
    }

    public static Bundle registrations(Context context) {
        return BudsStateProvider.call(context, "registrations", null);
    }

    public static void verifyAndRegister(Context context, BluetoothDevice device) throws IOException {
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
            throw new IOException("Tai nghe chưa được ghép nối");
        }
        // open() verifies the Buds 8 Lite hardware ID and authenticates the private profile.
        try (EarbudConnection connection = EarbudAdapters.REDMI_BUDS_8_LITE.connect(device)) {
            ScheduledFuture<?> timeout = DEADLINE.schedule(() -> {
                try {
                    connection.close();
                } catch (IOException ignored) {
                    // The transport may already be disconnected.
                }
            }, 6, TimeUnit.SECONDS);
            try {
                connection.open();
            } finally {
                timeout.cancel(false);
            }
        }
        if (BudsStateProvider.call(context, "register", BudsStateProvider.target(device.getAddress())) == null) {
            throw new IOException("Không lưu được tai nghe đã xác minh");
        }
    }

    public static boolean setConnectionPresentation(Context context, String mode) {
        Bundle args = new Bundle();
        args.putString("mode", mode);
        return BudsStateProvider.call(context, "setConnectionPresentation", args) != null;
    }

    public static Intent settings(BluetoothDevice device) {
        // The launcher only calls this for an already verified address.
        return SettingsRows.nativeSettingsIntent(device,
                EarbudAdapters.REDMI_BUDS_8_LITE.modelId() + ",000000000000000010000000");
    }

    private DashboardBridge() {}
}
