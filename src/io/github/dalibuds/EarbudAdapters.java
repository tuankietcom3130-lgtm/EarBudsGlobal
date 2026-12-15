// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.ActivityThread;
import android.app.Application;
import android.bluetooth.BluetoothDevice;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.io.IOException;
import java.util.Locale;

final class EarbudAdapters {
    static final EarbudAdapter REDMI_BUDS_8_LITE = new RedmiBuds8LiteAdapter();
    private static final EarbudAdapter[] REGISTERED = {REDMI_BUDS_8_LITE};

    private static volatile Set<String> registered = Collections.emptySet();
    private static boolean watching;

    private static synchronized void watchRegistrations() {
        if (watching) return;
        Application app = ActivityThread.currentApplication();
        if (app == null) return;
        try {
            app.getContentResolver().registerContentObserver(BudsStateProvider.REGISTRATIONS, false,
                    new ContentObserver(new Handler(Looper.getMainLooper())) {
                        @Override public void onChange(boolean selfChange) { loadRegistrations(app); }
                    });
            loadRegistrations(app);
            watching = true;
        } catch (RuntimeException error) {
            android.util.Log.w("EarBudsGlobal", "Pairing registry unavailable", error);
        }
    }

    private static void loadRegistrations(Application app) {
        Bundle result = BudsStateProvider.call(app, "registrations", null);
        if (result == null) return;
        ArrayList<String> addresses = result.getStringArrayList("addresses");
        if (addresses != null) registered = new HashSet<>(addresses);
    }

    static EarbudAdapter forDevice(BluetoothDevice device) {
        return device != null && device.getBondState() == BluetoothDevice.BOND_BONDED
                ? forAddress(device.getAddress()) : null;
    }

    static EarbudAdapter forAddress(String address) {
        for (EarbudAdapter adapter : REGISTERED) {
            if (adapter.matchesAddress(address)) return adapter;
        }
        return null;
    }

    static String addressKey(String address) {
        return address == null ? null : address.toUpperCase(Locale.ROOT);
    }

    private static final class RedmiBuds8LiteAdapter implements EarbudAdapter {
        @Override public String modelId() { return "01013A01"; }
        @Override public String displayName() { return "REDMI Buds 8 Lite"; }

        @Override public boolean matchesModel(Object id) {
            return id instanceof String && (modelId().equalsIgnoreCase((String) id)
                    || "020101005A".equalsIgnoreCase((String) id));
        }

        @Override public boolean matchesAddress(String address) {
            if (address == null) return false;
            watchRegistrations();
            return registered.contains(addressKey(address));
        }

        @Override public EarbudConnection connect(BluetoothDevice device) throws IOException {
            return new BudsSession(device);
        }
    }
}
