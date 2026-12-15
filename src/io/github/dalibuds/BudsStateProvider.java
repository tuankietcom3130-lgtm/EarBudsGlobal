// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.PendingIntent;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.bluetooth.BluetoothAdapter;
import android.content.SharedPreferences;
import java.util.HashSet;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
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
    static final String[] OPTIONS = {"popup", "focus", "retainCase"};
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
                || SETTINGS.equals(caller);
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
            return options;
        }
        if ("setOption".equals(method) && own && extras != null) {
            String requested = extras.getString("key");
            for (String key : OPTIONS) {
                if (!key.equals(requested)) continue;
                preferences().edit().putBoolean(key, extras.getBoolean("enabled")).apply();
                getContext().getContentResolver().notifyChange(OPTIONS_URI, null);
                getContext().getContentResolver().notifyChange(URI, null);
                return Bundle.EMPTY;
            }
            return null;
        }
        if (("saveArtwork".equals(method) && SETTINGS.equals(caller))
                || ("readArtwork".equals(method) && own)) {
            String address = address(extras);
            if (!BluetoothAdapter.checkBluetoothAddress(address)
                    || !preferences().getStringSet(ADDRESSES, java.util.Collections.emptySet()).contains(address)) {
                return null;
            }
            return artwork(method, address, extras);
        }
        if ("registrations".equals(method) && (own || MILINK.equals(caller)
                || FastConnectPopup.PACKAGE.equals(caller) || "com.android.settings".equals(caller))) {
            Bundle result = new Bundle();
            ArrayList<String> addresses = new ArrayList<>(preferences().getStringSet(
                    ADDRESSES, java.util.Collections.emptySet()));
            result.putStringArrayList(ADDRESSES, addresses);
            if (own) {
                Bundle artwork = new Bundle();
                for (String address : addresses) artwork.putLong(address, artworkFile(address).lastModified());
                result.putBundle("artworkVersions", artwork);
            }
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
        if ("readCase".equals(method) && SETTINGS.equals(caller)) {
            if (!enabled("retainCase")) return null;
            synchronized (this) {
                Bundle snapshot = snapshots.get(address(extras));
                if (snapshot == null) return null;
                int[] retained = snapshot.getIntArray("batteryRetained");
                if (retained == null || retained.length != 3) return null;
                Bundle result = new Bundle();
                result.putInt("casePercent", retained[2]);
                return result;
            }
        }
        if (FastConnectPopup.PACKAGE.equals(caller)
                && ("publish".equals(method) || "clear".equals(method))) {
            synchronized (this) {
                String address = address(extras);
                if ("publish".equals(method)) {
                    if (address == null) return Bundle.EMPTY;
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

    private File artworkFile(String address) {
        return new File(getContext().getFilesDir(), "headset_" + address.replace(':', '_') + ".png");
    }

    private synchronized Bundle artwork(String method, String address, Bundle extras) {
        File file = artworkFile(address);
        AtomicFile cache = new AtomicFile(file);
        try {
            if ("readArtwork".equals(method)) {
                if (file.length() == 0 || file.length() > SettingsArtwork.MAX_BYTES) return null;
                Bundle result = new Bundle();
                result.putByteArray("artwork", cache.readFully());
                return result;
            }
            byte[] bytes = extras.getByteArray("artwork");
            if (bytes == null || bytes.length == 0 || bytes.length > SettingsArtwork.MAX_BYTES) return null;
            if (file.length() == bytes.length && Arrays.equals(cache.readFully(), bytes)) return Bundle.EMPTY;
            FileOutputStream out = cache.startWrite();
            try {
                out.write(bytes);
                cache.finishWrite(out);
            } catch (IOException error) {
                cache.failWrite(out);
                throw error;
            }
            getContext().getContentResolver().notifyChange(URI, null);
            return Bundle.EMPTY;
        } catch (IOException error) {
            Log.w("DaliBudsSurfaces", "Settings artwork cache unavailable", error);
            return null;
        }
    }

    private boolean enabled(String option) {
        return preferences().getBoolean(option, true);
    }

    private Bundle forDisplay(Bundle snapshot) {
        Bundle copy = new Bundle(snapshot);
        if (!enabled("retainCase")) {
            int[] retained = copy.getIntArray("batteryRetained");
            if (retained != null && retained.length == 3) {
                copy.putIntArray("batteryRetained", new int[] {retained[0], retained[1], -1});
            }
        }
        return copy;
    }

    private SharedPreferences preferences() {
        return getContext().createDeviceProtectedStorageContext()
                .getSharedPreferences("verified_earbuds", Context.MODE_PRIVATE);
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
