// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.view.View;
import android.view.ViewGroup;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

final class SettingsRows {
    static final String TAG = "DaliBudsLite";
    private static final String KEY = "dali_buds_lite_controls";
    private static final String SEGMENT_KEY = KEY + "_modes";
    private static final String XIAOMI_CONFIG = "XIAOMICONFIG";
    // This device reported XIAOMI_ID in the owner's Fast Connect log.
    // MiuiHeadsetFragment.loadDevice reads ANC at index 16 of the 24-character support field.
    private static final int XIAOMI_ANC_INDEX = 16;
    private static final String XIAOMI_EMPTY_CAPABILITIES = "000000000000000000000000";
    private static final String[] MODES = {"Tắt", "Chống ồn", "Xuyên âm"};
    private static final String[] MODE_ICONS = {
        "miheadset_key_config_close", "miheadset_openanc", "miheadset_transparent"
    };
    private static final CharSequence[] PRESETS = {
        "Tiêu chuẩn", "Tăng âm bổng", "Tăng âm trầm", "Tăng giọng nói", "Tăng âm lượng", "Tùy chỉnh"
    };
    private static final int[] EQ_VALUES = {0, 6, 5, 1, 7, 10};
    private static final ParcelUuid[] AUDIO_SERVICES = {
        ParcelUuid.fromString("0000110b-0000-1000-8000-00805f9b34fb"),
        ParcelUuid.fromString("0000111e-0000-1000-8000-00805f9b34fb"),
        ParcelUuid.fromString("00001108-0000-1000-8000-00805f9b34fb")
    };
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor();
    private static final java.util.Set<String> BUSY_DEVICES = new java.util.HashSet<>();

    static void attach(Object fragment) throws ReflectiveOperationException {
        String screenName = fragment.getClass().getSimpleName();
        Activity activity = (Activity) fragment.getClass().getMethod("getActivity").invoke(fragment);
        Object screen = fragment.getClass().getMethod("getPreferenceScreen").invoke(fragment);
        if (activity == null || screen == null) {
            Log.d(TAG, screenName + ": preference screen not ready");
            return;
        }
        boolean legacy = "DeviceProfilesSettings".equals(screenName);
        Object cached = getField(fragment, legacy ? "mCachedDevice" : "cachedDevice");
        if (cached == null && !legacy) {
            Method getCached = fragment.getClass().getSuperclass().getDeclaredMethod("getCachedDevice");
            getCached.setAccessible(true);
            cached = getCached.invoke(fragment);
        }
        BluetoothDevice target = cached == null ? null
                : (BluetoothDevice) cached.getClass().getMethod("getDevice").invoke(cached);
        if (target == null || target.getBondState() != BluetoothDevice.BOND_BONDED) {
            Log.d(TAG, screenName + ": no bonded device");
            return;
        }
        if (screen.getClass().getMethod("findPreference", CharSequence.class).invoke(screen, KEY) != null) return;
        if (!(Boolean) cached.getClass().getMethod("isConnected").invoke(cached) || !isAudioDevice(target)) {
            Log.d(TAG, screenName + ": no connected audio device");
            return;
        }
        if (getNativeSupport(fragment, activity, target) != null) {
            // Leave the socket free for Xiaomi when the owner opens its controls.
            addControls(fragment, activity, screen, target, -1);
            return;
        }
        if (BUSY_DEVICES.contains(target.getAddress())) return;
        Log.d(TAG, screenName + ": checking earbuds hardware model");
        run(activity, target, session -> {
            try {
                return session.readNoiseMode();
            } catch (IOException error) {
                Log.d(TAG, "Model verified; listening mode unavailable", error);
                return -1;
            }
        }, mode -> {
            try {
                Class<?> type = fragment.getClass();
                if (!Boolean.TRUE.equals(type.getMethod("isResumed").invoke(fragment))
                        || type.getMethod("getPreferenceScreen").invoke(fragment) != screen) return;
                addControls(fragment, activity, screen, target, mode);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(TAG, "Cannot add inline controls to " + screenName, error);
            }
        }, failure -> Log.d(TAG, screenName + ": unable to verify Buds 8 Lite hardware"));
    }

    private static void addControls(Object fragment, Activity activity, Object screen,
            BluetoothDevice target, int initialMode) throws ReflectiveOperationException {
        ClassLoader loader = fragment.getClass().getClassLoader();
        Class<?> preference = Class.forName("androidx.preference.Preference", false, loader);
        Class<?> categoryType = Class.forName("androidx.preference.PreferenceCategory", false, loader);
        Context themed = (Context) preference.getMethod("getContext").invoke(screen);
        Object category = categoryType.getConstructor(Context.class).newInstance(themed);
        preference.getMethod("setKey", String.class).invoke(category, KEY);
        preference.getMethod("setTitle", CharSequence.class).invoke(category, "Buds 8 Lite");
        preference.getMethod("setOrder", int.class).invoke(category, 1);
        Object status = preference.getConstructor(Context.class).newInstance(themed);
        preference.getMethod("setTitle", CharSequence.class).invoke(status, "Chế độ nghe");
        preference.getMethod("setSelectable", boolean.class).invoke(status, false);

        Class<?> widget = Class.forName("com.android.settingslib.widget.SegmentedButtonPreference", false, loader);
        Object segmented = widget.getConstructor(Context.class).newInstance(themed);
        preference.getMethod("setKey", String.class).invoke(segmented, SEGMENT_KEY);
        Method setup = widget.getMethod("setUpButton", int.class, String.class, Drawable.class);
        Method visible = widget.getMethod("setButtonVisibility", int.class, boolean.class);
        for (int i = 0; i < MODES.length; i++) {
            int iconId = themed.getResources().getIdentifier(MODE_ICONS[i], "drawable", themed.getPackageName());
            Drawable icon = themed.getDrawable(iconId == 0 ? android.R.drawable.ic_media_play : iconId);
            setup.invoke(segmented, i, MODES[i], icon.mutate());
            visible.invoke(segmented, i, true);
        }
        visible.invoke(segmented, 3, false);

        HearingModes modes = new HearingModes(activity, target, segmented, status);
        modes.installListener();
        Object equalizer = row(preference, themed, "Bộ chỉnh âm", "EQ cài sẵn hoặc tùy chỉnh 10 dải",
                () -> openEq(activity, target));
        modes.initialize(initialMode);

        Class<?> group = categoryType.getSuperclass();
        Method addPreference = group.getMethod("addPreference", preference);
        Method removePreference = group.getMethod("removePreference", preference);
        // The parent assigns the category's PreferenceManager and IDs before it can accept children.
        if (!Boolean.TRUE.equals(addPreference.invoke(screen, category))) {
            throw new IllegalStateException("Settings rejected the Buds category");
        }
        try {
            for (Object control : new Object[] {status, segmented, equalizer}) {
                if (!Boolean.TRUE.equals(addPreference.invoke(category, control))) {
                    throw new IllegalStateException("Settings rejected a Buds control");
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            try {
                removePreference.invoke(screen, category);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError cleanupError) {
                error.addSuppressed(cleanupError);
            }
            throw error;
        }
        Log.i(TAG, "Inline controls added to " + fragment.getClass().getSimpleName());
    }

    static boolean openFromList(Object fragment, Object cached) throws ReflectiveOperationException {
        if (cached == null) return false;
        BluetoothDevice target = (BluetoothDevice) cached.getClass().getMethod("getDevice").invoke(cached);
        if (target == null || target.getBondState() != BluetoothDevice.BOND_BONDED) return false;
        Map<?, ?> cache = (Map<?, ?>) getField(fragment, "mCachedDeviceInfoList");
        Object entry = cache == null ? null : cache.get(target);
        String reported = entry == null ? null : (String) getField(entry, "mConfig");
        String support = buildNativeSupport(target, reported);
        if (support == null) return false;
        Activity activity = (Activity) fragment.getClass().getMethod("getActivity").invoke(fragment);
        if (activity == null || !active(activity)) return false;
        return openNativeSettings(activity, target, support);
    }

    private static String getNativeSupport(Object fragment, Activity activity, BluetoothDevice target)
            throws ReflectiveOperationException {
        Bundle args = (Bundle) fragment.getClass().getMethod("getArguments").invoke(fragment);
        String reported = args == null ? null : args.getString(XIAOMI_CONFIG);
        Intent source = activity.getIntent();
        if ((reported == null || reported.isEmpty()) && source != null
                && target.equals(source.getParcelableExtra("device"))) {
            reported = source.getStringExtra(XIAOMI_CONFIG);
        }
        return buildNativeSupport(target, reported);
    }

    private static String buildNativeSupport(BluetoothDevice target, String reported) {
        EarbudAdapter adapter = EarbudAdapters.REDMI_BUDS_8_LITE;
        String capabilities = XIAOMI_EMPTY_CAPABILITIES;
        if (reported != null && !reported.isEmpty()) {
            String[] fields = reported.split(",", -1);
            if (!adapter.matchesModel(fields[0])) {
                Log.i(TAG, "Xiaomi page skipped: different reported device ID");
                return null;
            }
            if (fields.length == 2 && fields[1].matches("[01]{24}")) capabilities = fields[1];
        } else if (!adapter.matchesAddress(target.getAddress())) {
            Log.i(TAG, "Xiaomi page skipped: no model ID for this headset");
            return null;
        }
        StringBuilder flags = new StringBuilder(capabilities);
        flags.setCharAt(XIAOMI_ANC_INDEX, '1');
        return adapter.modelId() + "," + flags;
    }

    static Intent nativeSettingsIntent(BluetoothDevice target) {
        String support = buildNativeSupport(target, null);
        return support == null ? null : nativeSettingsIntent(target, support);
    }

    static Intent nativeSettingsIntent(BluetoothDevice target, String support) {
        return new Intent()
                .setClassName("com.android.settings",
                        "com.android.settings.bluetooth.MiuiHeadsetActivityPlugin")
                .putExtra(BluetoothDevice.EXTRA_DEVICE, target)
                .putExtra("bluetoothaddress", target.getAddress())
                .putExtra("COME_FROM", "MIUI_BLUETOOTH_SETTINGS")
                .putExtra("MIUI_HEADSET_SUPPORT", support);
    }

    private static boolean openNativeSettings(Activity activity, BluetoothDevice target, String support) {
        try {
            String model = support.substring(0, support.indexOf(','));
            activity.startActivity(nativeSettingsIntent(target, support));
            Log.i(TAG, "Opened Xiaomi plugin entry for " + model
                    + " (ANC flag " + support.charAt(model.length() + 1 + XIAOMI_ANC_INDEX) + ")");
            return true;
        } catch (RuntimeException error) {
            Log.w(TAG, "Cannot open Xiaomi plugin entry", error);
            toast(activity, "Chưa mở được trang Xiaomi");
            return false;
        }
    }

    static boolean openFromBatteryPopup(Activity activity, BluetoothDevice target) {
        if (!FastConnectPopup.matchesDevice(target)) return false;
        String support = buildNativeSupport(target, null);
        return support != null && openNativeSettings(activity, target, support);
    }

    static void showSegmentedButtons(Object segmented) throws ReflectiveOperationException {
        Object key = segmented.getClass().getMethod("getKey").invoke(segmented);
        if (SEGMENT_KEY.equals(key)) {
            Object group = getField(segmented, "buttonGroup");
            if (group instanceof View) ((View) group).setVisibility(View.VISIBLE);
        }
    }

    private static boolean isAudioDevice(BluetoothDevice device) {
        BluetoothClass type = device.getBluetoothClass();
        if (type != null && type.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO) return true;
        ParcelUuid[] services = device.getUuids();
        if (services == null) return false;
        for (ParcelUuid service : services) {
            for (ParcelUuid audioService : AUDIO_SERVICES) {
                if (audioService.equals(service)) return true;
            }
        }
        return false;
    }

    private static final class HearingModes {
        private final Activity activity;
        private final BluetoothDevice device;
        private final Object segmented, status;
        private final Method setSummary, setChecked, enable;
        private int selected = -1;
        private boolean pending;

        HearingModes(Activity activity, BluetoothDevice device, Object segmented, Object status)
                throws ReflectiveOperationException {
            this.activity = activity;
            this.device = device;
            this.segmented = segmented;
            this.status = status;
            setSummary = status.getClass().getMethod("setSummary", CharSequence.class);
            setChecked = segmented.getClass().getMethod("setCheckedIndex", int.class);
            enable = segmented.getClass().getMethod("setButtonEnabled", int.class, boolean.class);
        }

        void installListener() throws ReflectiveOperationException {
            Class<?> widget = segmented.getClass();
            Class<?> listener = Class.forName(
                    "com.google.android.material.button.MaterialButtonToggleGroup$OnButtonCheckedListener",
                    false, widget.getClassLoader());
            Object proxy = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[] {listener},
                    (self, method, args) -> {
                        switch (method.getName()) {
                            case "onButtonChecked":
                                if (Boolean.TRUE.equals(args[2]) && !pending) {
                                    ViewGroup group = (ViewGroup) args[0];
                                    int index = group.indexOfChild(group.findViewById((int) args[1]));
                                    if (index >= 0 && index < MODES.length && index != selected) change(index);
                                }
                                return null;
                            case "hashCode": return System.identityHashCode(self);
                            case "equals": return self == args[0];
                            case "toString": return "Buds 8 Lite hearing modes";
                            default: return null;
                        }
                    });
            widget.getMethod("setOnButtonClickListener", listener).invoke(segmented, proxy);
        }

        void initialize(int mode) {
            selected = mode;
            render(mode < 0 ? "Chưa đọc được chế độ hiện tại" : MODES[mode]);
        }

        private void change(int index) {
            update(session -> {
                session.setNoiseMode(index);
                return index;
            }, "Đang áp dụng " + MODES[index].toLowerCase(Locale.ROOT) + "…");
        }

        private void update(Task<Integer> task, String message) {
            String address = device.getAddress();
        if (!BUSY_DEVICES.add(address)) {
                render("Đang xử lý thao tác trước");
                return;
            }
            pending = true;
            render(message);
            run(activity, device, task, confirmed -> {
                selected = confirmed;
                pending = false;
                render(MODES[confirmed]);
            }, failure -> {
                selected = -1;
                pending = false;
                render("Chưa xác nhận được chế độ");
                toast(activity, "Buds 8 Lite: " + failure.getLocalizedMessage());
            });
        }

        private void render(CharSequence text) {
            try {
                setSummary.invoke(status, text);
                setChecked.invoke(segmented, selected);
                for (int i = 0; i < MODES.length; i++) enable.invoke(segmented, i, !pending);
            } catch (ReflectiveOperationException e) {
                Log.w(TAG, "Cannot update hearing modes", e);
            }
        }
    }

    private static Object getField(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                // Continue through the Settings fragment hierarchy.
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object row(Class<?> preference, Context context, String title, String summary,
            Runnable action) throws ReflectiveOperationException {
        Object row = preference.getConstructor(Context.class).newInstance(context);
        preference.getMethod("setTitle", CharSequence.class).invoke(row, title);
        preference.getMethod("setSummary", CharSequence.class).invoke(row, summary);
        Class<?> listener = Class.forName("androidx.preference.Preference$OnPreferenceClickListener",
                false, preference.getClassLoader());
        Object proxy = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[] {listener},
                (self, method, args) -> {
                    switch (method.getName()) {
                        case "onPreferenceClick": action.run(); return true;
                        case "hashCode": return System.identityHashCode(self);
                        case "equals": return self == args[0];
                        case "toString": return title;
                        default: return null;
                    }
                });
        preference.getMethod("setOnPreferenceClickListener", listener).invoke(row, proxy);
        return row;
    }

    private static void openEq(Activity activity, BluetoothDevice device) {
        run(activity, device, EarbudConnection::readEq, preset -> {
            int checked = -1;
            for (int i = 0; i < EQ_VALUES.length; i++) {
                if (EQ_VALUES[i] == preset) checked = i;
            }
            showDialog(activity, "Bộ chỉnh âm", PRESETS, checked, (dialog, index) -> {
                dialog.dismiss();
                if (EQ_VALUES[index] == 10) {
                    run(activity, device, EarbudConnection::readCurve, curve -> editCurve(activity, device, curve));
                } else {
                    run(activity, device, session -> {
                        session.setEq(EQ_VALUES[index]);
                        return index;
                    }, applied -> toast(activity, "Đã áp dụng EQ: " + PRESETS[applied]));
                }
            }, null, null);
        });
    }

    private static void editCurve(Activity activity, BluetoothDevice device, int[] curve) {
        ScrollView scroll = new ScrollView(activity);
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * activity.getResources().getDisplayMetrics().density);
        controls.setPadding(padding, 0, padding, 0);
        scroll.addView(controls);
        for (int i = 0; i < curve.length; i++) {
            final int band = i;
            TextView label = new TextView(activity);
            int frequency = BudsSession.FREQUENCIES[i];
            SeekBar level = new SeekBar(activity);
            level.setMax(12);
            level.setProgress(Math.max(-6, Math.min(6, curve[i])) + 6);
            label.setText(frequency + " Hz   " + (level.getProgress() - 6) + " dB");
            level.setContentDescription(frequency + " Hz");
            level.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seek, int value, boolean user) {
                    label.setText(frequency + " Hz   " + (value - 6) + " dB");
                }
                @Override public void onStartTrackingTouch(SeekBar seek) {}
                @Override public void onStopTrackingTouch(SeekBar seek) {}
            });
            level.setTag(band);
            controls.addView(label);
            controls.addView(level);
        }
        showDialog(activity, "EQ tùy chỉnh", null, -1, null, scroll, (dialog, button) -> {
                    for (int i = 0; i < controls.getChildCount(); i++) {
                        if (controls.getChildAt(i) instanceof SeekBar) {
                            SeekBar bar = (SeekBar) controls.getChildAt(i);
                            curve[(int) bar.getTag()] = bar.getProgress() - 6;
                        }
                    }
                    run(activity, device, session -> {
                        session.setCurve(curve);
                        return true;
                    }, applied -> toast(activity, "Đã áp dụng EQ tùy chỉnh"));
        });
    }

    private static void showDialog(Activity activity, String title, CharSequence[] choices, int checked,
            DialogInterface.OnClickListener choose, View view, DialogInterface.OnClickListener apply) {
        try {
            Class<?> type = Class.forName("miuix.appcompat.app.AlertDialog$Builder", false,
                    activity.getClassLoader());
            Object builder = type.getConstructor(Context.class).newInstance(activity);
            type.getMethod("setTitle", CharSequence.class).invoke(builder, title);
            type.getMethod("setNegativeButton", CharSequence.class, DialogInterface.OnClickListener.class)
                    .invoke(builder, apply == null ? "Đóng" : "Hủy", null);
            if (choices != null) {
                type.getMethod("setSingleChoiceItems", CharSequence[].class, int.class,
                        DialogInterface.OnClickListener.class).invoke(builder, choices, checked, choose);
            }
            if (view != null) {
                type.getMethod("setView", View.class).invoke(builder, view);
                type.getMethod("setPositiveButton", CharSequence.class, DialogInterface.OnClickListener.class)
                        .invoke(builder, "Áp dụng", apply);
            }
            type.getMethod("show").invoke(builder);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "Cannot open MIUIX dialog", error);
            AlertDialog.Builder fallback = new AlertDialog.Builder(activity).setTitle(title)
                    .setNegativeButton(apply == null ? "Đóng" : "Hủy", null);
            if (choices != null) fallback.setSingleChoiceItems(choices, checked, choose);
            if (view != null) fallback.setView(view).setPositiveButton("Áp dụng", apply);
            fallback.show();
        }
    }

    private static boolean active(Activity activity) {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    private static <T> void run(Activity activity, BluetoothDevice device, Task<T> task, Result<T> result) {
        run(activity, device, task, result,
                error -> toast(activity, "Không áp dụng được: " + error.getLocalizedMessage()));
    }

    private static <T> void run(Activity activity, BluetoothDevice device, Task<T> task, Result<T> result,
            Result<Exception> failure) {
        String address = device.getAddress();
        if (!BUSY_DEVICES.add(address)) {
            toast(activity, "Đang xử lý thao tác trước");
            return;
        }
        EarbudAdapter known = EarbudAdapters.forDevice(device);
        // The existing Settings fallback probes a connected headset and verifies its hardware ID.
        EarbudAdapter adapter = known == null ? EarbudAdapters.REDMI_BUDS_8_LITE : known;
        WORK.execute(() -> {
            try {
                T value;
                try (EarbudConnection session = adapter.connect(device)) {
                    value = execute(session, task);
                }
                MAIN.post(() -> {
                    BUSY_DEVICES.remove(address);
                    if (active(activity)) result.show(value);
                });
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Buds 8 Lite operation failed", error);
                MAIN.post(() -> {
                    BUSY_DEVICES.remove(address);
                    if (active(activity)) failure.show(error);
                });
            }
        });
    }

    private static <T> T execute(EarbudConnection session, Task<T> task) throws IOException {
        ScheduledFuture<?> timeout = TIMER.schedule(() -> {
            try {
                session.close();
            } catch (IOException ignored) {
                // The socket can have closed independently.
            }
        }, 9, TimeUnit.SECONDS);
        try {
            session.open();
            return task.run(session);
        } finally {
            timeout.cancel(false);
        }
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private interface Task<T> { T run(EarbudConnection session) throws IOException; }
    private interface Result<T> { void show(T value); }
}
