// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.PendingIntent;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.bluetooth.BluetoothAdapter;
import android.content.SharedPreferences;
import java.util.HashSet;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public final class BudsStateProvider extends ContentProvider {
    static final Uri URI = Uri.parse("content://io.github.dalibuds.reconnect.state");
    static final Uri REGISTRATIONS = URI.buildUpon().appendPath("registrations").build();
    static final Uri OPTIONS_URI = URI.buildUpon().appendPath("options").build();
    private static final String ADDRESSES = "addresses";
    static final String MILINK = "com.milink.service";
    static final String SETTINGS = "com.android.settings";
    static final String[] OPTIONS = {"focus", "retainCase"};
    private final Bundle responding = new Bundle();
    private final Map<String, Bundle> snapshots = new LinkedHashMap<>();

    static Bundle target(String address) {
        Bundle target = new Bundle();
        target.putString("address", EarbudAdapters.addressKey(address));
        return target;
    }

    private static String address(Bundle extras) {
        return extras == null ? null : EarbudAdapters.addressKey(extras.getString("address"));
    }

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        String caller = getCallingPackage();
        boolean own = Binder.getCallingUid() == Process.myUid();
        boolean scoped = FastConnectPopup.PACKAGE.equals(caller) || MILINK.equals(caller)
                || SETTINGS.equals(caller) || "com.android.bluetooth".equals(caller);
        if ("ready".equals(method) && scoped) {
            synchronized (this) {
                responding.putBoolean(caller, true);
            }
            getContext().getContentResolver().notifyChange(URI, null);
            return Bundle.EMPTY;
        }
        if ("resetReady".equals(method) && own && extras != null) {
            synchronized (this) {
                String target = extras.getString("scope");
                responding.remove(target);
                if (FastConnectPopup.PACKAGE.equals(target)) snapshots.clear();
            }
            getContext().getContentResolver().notifyChange(URI, null);
            return Bundle.EMPTY;
        }
        if ("options".equals(method) && (own || scoped)) {
            Bundle options = new Bundle();
            for (String key : OPTIONS) options.putBoolean(key, enabled(key));
            options.putString("connectionPresentation", ConnectionPresentation.read(
                    preferences().getString("connectionPresentation", null), enabled("popup")).name());
            return options;
        }
        if ("setConnectionPresentation".equals(method) && own && extras != null) {
            String mode = extras.getString("mode");
            if (!ConnectionPresentation.isValid(mode)) return null;
            preferences().edit().putString("connectionPresentation", mode).apply();
            notifyOptionsChanged();
            return Bundle.EMPTY;
        }
        if ("setOption".equals(method) && own && extras != null) {
            String requested = extras.getString("key");
            for (String key : OPTIONS) {
                if (!key.equals(requested)) continue;
                preferences().edit().putBoolean(key, extras.getBoolean("enabled")).apply();
                notifyOptionsChanged();
                return Bundle.EMPTY;
            }
            return null;
        }
        if ("registrations".equals(method) && (own || MILINK.equals(caller)
                || FastConnectPopup.PACKAGE.equals(caller) || "com.android.settings".equals(caller)
                || "com.android.bluetooth".equals(caller))) {
            Bundle result = new Bundle();
            ArrayList<String> addresses = new ArrayList<>(preferences().getStringSet(
                    ADDRESSES, java.util.Collections.emptySet()));
            result.putStringArrayList(ADDRESSES, addresses);
            return result;
        }
        if ("register".equals(method) && own) {
            String address = address(extras);
            if (!BluetoothAdapter.checkBluetoothAddress(address)) return null;
            synchronized (this) {
                SharedPreferences prefs = preferences();
                HashSet<String> addresses = new HashSet<>(prefs.getStringSet(
                        ADDRESSES, java.util.Collections.emptySet()));
                addresses.add(address);
                if (!prefs.edit().putStringSet(ADDRESSES, addresses).commit()) return null;
            }
            getContext().getContentResolver().notifyChange(REGISTRATIONS, null);
            return Bundle.EMPTY;
        }
        if (("read".equals(method) && MILINK.equals(caller)) || ("dashboard".equals(method) && own)) {
            synchronized (this) {
                Bundle result = new Bundle();
                ArrayList<Bundle> devices = new ArrayList<>();
                for (Bundle snapshot : snapshots.values()) devices.add(forDisplay(snapshot));
                if (own) result.putBundle("responding", new Bundle(responding));
                result.putParcelableArrayList("devices", devices);
                return result;
            }
        }
        if ("readPopup".equals(method) && Binder.getCallingUid() == Process.myUid()) {
            synchronized (this) {
                Bundle snapshot = snapshots.get(address(extras));
                return snapshot == null ? null : forDisplay(snapshot);
            }
        }
        if ("focusPopup".equals(method) && FastConnectPopup.PACKAGE.equals(caller)) {
            synchronized (this) {
                String address = address(extras);
                Bundle snapshot = snapshots.get(address);
                if (snapshot == null) return null;
                long session = snapshot.getLong("session", -1);
                if (session < 0) return null;
                Context host = getContext();
                Intent panel = new Intent(host, FocusPopupActivity.class)
                        .setIdentifier("focus-buds-" + address + "-" + session)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra("address", address).putExtra("session", session);
                Bundle result = new Bundle();
                result.putParcelable("panel", PendingIntent.getActivity(host, 34, panel,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
                return result;
            }
        }
        if ("connectionArtwork".equals(method) && FastConnectPopup.PACKAGE.equals(caller)) {
            Context context = getContext();
            int id = context.getResources().getIdentifier("redmi_buds_8_lite", "drawable",
                    context.getPackageName());
            if (id == 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            Bitmap image = BitmapFactory.decodeResource(context.getResources(), id, options);
            if (image == null) return null;
            Bundle result = new Bundle();
            result.putParcelable("icon", Icon.createWithBitmap(image));
            return result;
        }
        if ("readCase".equals(method) && (SETTINGS.equals(caller) || FastConnectPopup.PACKAGE.equals(caller))) {
            String target = address(extras);
            if (!enabled("retainCase") || !BluetoothAdapter.checkBluetoothAddress(target)) return null;
            Bundle result = new Bundle();
            result.putInt("casePercent", CaseBattery.forDisplay(-1,
                    preferences().getInt(caseKey(target), -1), true));
            return result;
        }
        if (FastConnectPopup.PACKAGE.equals(caller)
                && ("publish".equals(method) || "clear".equals(method))) {
            synchronized (this) {
                String address = address(extras);
                if ("publish".equals(method)) {
                    if (!BluetoothAdapter.checkBluetoothAddress(address)) return Bundle.EMPTY;
                    int[] battery = extras.getIntArray("battery");
                    int percent = battery != null && battery.length == 3 ? CaseBattery.percent(battery[2]) : -1;
                    if (percent >= 0 && preferences().getInt(caseKey(address), -1) != percent) {
                        preferences().edit().putInt(caseKey(address), percent).apply();
                    }
                    snapshots.put(address, new Bundle(extras));
                } else if (extras == null) {
                    snapshots.clear();
                } else if (address != null) {
                    snapshots.remove(address);
                }
            }
            getContext().getContentResolver().notifyChange(URI, null);
            return Bundle.EMPTY;
        }
        throw new SecurityException("Unsupported Buds state caller");
    }

    private void notifyOptionsChanged() {
        getContext().getContentResolver().notifyChange(OPTIONS_URI, null);
        getContext().getContentResolver().notifyChange(URI, null);
    }

    private boolean enabled(String option) {
        return preferences().getBoolean(option, true);
    }

    private static String caseKey(String address) {
        return "caseBattery." + address;
    }

    private Bundle forDisplay(Bundle snapshot) {
        Bundle copy = new Bundle(snapshot);
        int[] retained = copy.getIntArray("batteryRetained");
        if (retained != null && retained.length == 3) {
            int percent = CaseBattery.forDisplay(-1,
                    preferences().getInt(caseKey(address(snapshot)), retained[2]), enabled("retainCase"));
            copy.putIntArray("batteryRetained", new int[] {retained[0], retained[1], percent});
        }
        return copy;
    }

    private SharedPreferences preferences() {
        return getContext().createDeviceProtectedStorageContext()
                .getSharedPreferences("verified_earbuds", Context.MODE_PRIVATE);
    }

    static Icon headsetArtwork(Context context) {
        Bundle result = call(context, "connectionArtwork", null);
        Icon icon = result == null ? null : result.getParcelable("icon", Icon.class);
        return icon != null ? icon : Icon.createWithResource(context, android.R.drawable.stat_sys_data_bluetooth);
    }

    static Bundle call(Context context, String method, Bundle state) {
        try {
            return context.getContentResolver().call(URI, method, null, state);
        } catch (RuntimeException error) {
            Log.w("DaliBudsSurfaces", "State bridge " + method + " failed", error);
            return null;
        }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args,
            String order) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection,
            String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
