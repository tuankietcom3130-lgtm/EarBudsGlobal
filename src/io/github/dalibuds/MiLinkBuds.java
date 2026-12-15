// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.Application;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import io.github.libxposed.api.XposedModule;
import static io.github.dalibuds.HyperEarsMiLinkPort.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.WeakHashMap;
import java.lang.ref.WeakReference;
import java.util.concurrent.CompletableFuture;

/** Projects one connected Buds session onto the Xiaomi runtime interfaces used by HyperEars. */
final class MiLinkBuds {
    private static final String HEADSET = "com.miui.headset.runtime.";
    private static final String SDK = "com.xiaomi.mxbluetoothsdk.";
    private static final String CONTROLLER = HEADSET + "AncBatteryController";
    private static final String BRIDGE = "com.miui.circulate.api.protocol.headset.";
    private Context context;
    private XposedModule module;
    private ClassLoader loader;
    private volatile Map<String, Bundle> devices = Collections.emptyMap();
    private volatile Object controller;
    private volatile Object profileContext;
    private final Set<Object> runtimeOwners = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<Object, Boolean>()));
    private static final long BATTERY_POLL_MS = 5000;
    private Handler mainHandler;
    private Method refreshNativeBattery;
    private final Runnable pollBattery = this::pollBattery;
    private WeakReference<View> activeCard = new WeakReference<>(null);

    void install(XposedModule module, ClassLoader loader) {
        this.module = module;
        this.loader = loader;
        hook(module, Instrumentation.class, "callApplicationOnCreate", void.class, chain -> {
            Application app = (Application) chain.getArg(0);
            if (BudsStateProvider.MILINK.equals(app.getPackageName()) && context == null) start(app);
            return chain.proceed();
        }, Application.class);
        Class<?> anc = type(loader, CONTROLLER);
        hook(module, anc, "getAncState", int.class, chain -> {
            controller = chain.getThisObject();
            Bundle current = forDevice(chain.getArg(0));
            return current == null || current.getInt("mode", -1) < 0 ? chain.proceed() : current.getInt("mode");
        }, BluetoothDevice.class);
        hook(module, anc, "getSwitchState", int.class, chain ->
                forAddress(chain.getArg(0)) == null ? chain.proceed() : 1, String.class);
        hook(module, anc, "setAncStateBlock", int.class, chain -> {
            Bundle current = forDevice(chain.getArg(0));
            if (current == null) return chain.proceed();
            controller = chain.getThisObject();
            int mode = (Integer) chain.getArg(1);
            return supports(mode) && send(action(current, mode)) ? OPERATION_SUCCESS : 0;
        }, BluetoothDevice.class, int.class);

        hook(module, anc, "getHeadsetPropertyBlock", int.class, chain -> {
            Bundle current = forDevice(chain.getArg(0));
            if (current == null) return chain.proceed();
            controller = chain.getThisObject();
            notifyProperties(current.getParcelable("device", BluetoothDevice.class), PROPERTY_CHANGED);
            return OPERATION_SUCCESS;
        }, BluetoothDevice.class);
        Class<?> profile = type(loader, HEADSET + "ProfileContext");
        hook(module, profile, "getBatteryLevel", List.class, chain -> {
            Bundle current = forDevice(chain.getArg(0));
            if (current != null) profileContext = chain.getThisObject();
            return batteryForDisplay(chain.proceed(), current);
        }, BluetoothDevice.class);

        hook(module, anc, "getBatteryLevelCache", List.class, chain ->
                batteryForDisplay(chain.proceed(), forDevice(chain.getArg(0))), BluetoothDevice.class);

        Class<?> service = type(loader, SDK + "service.MxBluetoothService");
        Class<?> manager = type(loader, SDK + "manager.MxBluetoothManager");
        if (!admission(module, service)) admission(module, manager);
        for (Class<?> owner : new Class<?>[] {service, manager}) {
            hook(module, owner, "getDeviceId", String.class, chain -> {
                if (!isTarget(chain.getArg(0))) return chain.proceed();
                if (chain.getThisObject() != null) runtimeOwners.add(chain.getThisObject());
                return TWS_DEVICE_ID;
            }, BluetoothDevice.class);
            hook(module, owner, "isMiTWS", boolean.class, chain ->
                    FastConnectPopup.matchesAddress((String) chain.getArg(0)) ? true : chain.proceed(), String.class);
            hookNoiseCommand(module, owner, "openAnc", 1);
            hookNoiseCommand(module, owner, "openTransparent", 2);
            hookNoiseCommand(module, owner, "closeAnc", 0);
        }
        for (String owner : new String[] {"QueryLocal", "QueryServer"}) {
            hook(module, type(loader, HEADSET + owner), "getSupportAncMode", int.class, chain ->
                    forAddress(chain.getArg(0)) == null ? chain.proceed() : RAW_ANC_ALL_MODES, String.class, String.class);
        }
        Class<?> info = type(loader, "com.miui.headset.api.HeadsetInfo");
        for (String getter : new String[] {"getPowers", "component4"}) {
            hook(module, info, getter, List.class, chain ->
                    batteryForDisplay(chain.proceed(), forAddress(address(chain.getThisObject()))));
        }
        for (String getter : new String[] {"getMode", "component5", "getSwitchState", "component8"}) {
            hook(module, info, getter, int.class, chain -> {
                Bundle current = forAddress(address(chain.getThisObject()));
                if (current == null) return chain.proceed();
                if ("getSwitchState".equals(getter) || "component8".equals(getter)) return 1;
                int mode = current.getInt("mode", -1);
                return mode < 0 ? chain.proceed() : mode;
            });
        }
    }

    private void installNavigation() {
        Class<?> serviceInfo = type(loader, "com.miui.circulate.api.service.CirculateServiceInfo");
        if (serviceInfo != null && versionCode() == 180020012L) {
            installDaliDisplay(serviceInfo);
            installDaliSettingsClick();
        }
        if (serviceInfo != null && !navigation(module, loader, serviceInfo,
                "HeadsetServiceController", "switchToHeadsetActivity")) {
            long version = versionCode();
            if (version == 170020001L) navigation(module, loader, serviceInfo, "b0", "e0");
            if (version == 170020200L) navigation(module, loader, serviceInfo, "c0", "j0");
        }
    }

    private long versionCode() {
        if (context == null) return -1;
        try {
            return context.getPackageManager().getPackageInfo(BudsStateProvider.MILINK, 0).getLongVersionCode();
        } catch (android.content.pm.PackageManager.NameNotFoundException error) {
            return -1;
        }
    }

    private void start(Application app) {
        context = app;
        mainHandler = new Handler(app.getMainLooper());
        try {
            app.getContentResolver().registerContentObserver(BudsStateProvider.URI, false,
                    new ContentObserver(mainHandler) {
                        @Override public void onChange(boolean ownChange) { refresh(); }
                    });
        } catch (RuntimeException error) {
            Log.w(FocusCard.TAG, "MiLink state observer unavailable", error);
        }
        installNavigation();
        installDaliBattery();
        BudsStateProvider.call(app, "ready", null);
        refresh();
    }

    private void refresh() {
        Map<String, Bundle> before = devices;
        Bundle result = BudsStateProvider.call(context, "read", null);
        Map<String, Bundle> updated = new HashMap<>();
        if (result != null) {
            ArrayList<Bundle> snapshots = result.getParcelableArrayList("devices", Bundle.class);
            if (snapshots != null) {
                for (Bundle snapshot : snapshots) {
                    String address = EarbudAdapters.addressKey(snapshot.getString("address"));
                    if (address != null) updated.put(address, snapshot);
                }
            }
        }
        View card = activeCard.get();
        Bundle previousCard = card == null ? null : cardState(card);
        devices = updated;
        Bundle currentCard = card == null ? null : cardState(card);
        if (card != null && card.isAttachedToWindow() && refreshNativeBattery != null
                && batteryChanged(previousCard, currentCard)) refreshCardBattery(card);
        if (currentCard != null && !mainHandler.hasCallbacks(pollBattery)) {
            mainHandler.post(pollBattery);
        }

        Set<String> addresses = new HashSet<>(before.keySet());
        addresses.addAll(updated.keySet());
        for (String address : addresses) {
            Bundle previous = before.get(address);
            Bundle current = updated.get(address);
            BluetoothDevice device = (current == null ? previous : current)
                    .getParcelable("device", BluetoothDevice.class);
            if (batteryChanged(previous, current)) notifyProperties(device, PROPERTY_CHANGED);
            if (current != null && (previous == null
                    || previous.getLong("session") != current.getLong("session")
                    || previous.getInt("mode", -1) != current.getInt("mode", -1)
                    || previous.getLong("ancResultAt") != current.getLong("ancResultAt"))) {
                notifyProperties(device, ANC_CHANGED);
                notifyAncCallbacks(device, current.getInt("mode", -1));
            }
        }
    }

    private static boolean batteryChanged(Bundle previous, Bundle current) {
        if (previous == null || current == null) return previous != current;
        return previous.getLong("session") != current.getLong("session")
                || previous.getLong("batteryAt") != current.getLong("batteryAt")
                || !java.util.Arrays.equals(previous.getIntArray("batteryRetained"),
                        current.getIntArray("batteryRetained"));
    }

    // Port of HyperEars notifyHeadsetPropertyChanged / propertyChangeListeners.
    private void notifyProperties(BluetoothDevice device, int updateType) {
        if (device == null) return;
        for (Object owner : new Object[] {controller, profileContext}) {
            if (owner == null) continue;
            try {
                Field field = owner.getClass().getDeclaredField("headsetPropertyChangeListener");
                field.setAccessible(true);
                Object listener = field.get(owner);
                if (listener == null) continue;
                for (Method method : listener.getClass().getMethods()) {
                    if (!"invoke".equals(method.getName()) || method.getParameterCount() != 2
                            || !method.getParameterTypes()[0].isAssignableFrom(BluetoothDevice.class)) continue;
                    method.setAccessible(true);
                    method.invoke(listener, device, updateType);
                    return;
                }
            } catch (ReflectiveOperationException | RuntimeException error) {
                Log.w(FocusCard.TAG, "MiLink property callback unavailable: " + updateType, error);
            }
        }
    }

    // Port of HyperEars MiLinkServiceHook.notifyRuntimeChanged for confirmed ANC changes.
    private void notifyAncCallbacks(BluetoothDevice device, int mode) {
        if (device == null || !supports(mode)) return;
        List<Object> owners;
        synchronized (runtimeOwners) {
            owners = new ArrayList<>(runtimeOwners);
        }
        Set<Object> callbacks = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Object owner : owners) {
            for (String name : new String[] {"mCallbacks", "callbacks"}) {
                try {
                    Field field = owner.getClass().getDeclaredField(name);
                    field.setAccessible(true);
                    Object value = field.get(owner);
                    if (value instanceof Collection<?>) callbacks.addAll((Collection<?>) value);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // A given MiLink SDK build can expose only one of these fields.
                }
            }
        }
        for (Object callback : callbacks) {
            if (callback == null) continue;
            for (String name : new String[] {"onAncStateChanged", "onReportAncState"}) {
                try {
                    Method method = callback.getClass().getMethod(name, BluetoothDevice.class, int.class);
                    method.setAccessible(true);
                    method.invoke(callback, device, mode);
                } catch (NoSuchMethodException ignored) {
                    // Different callback interfaces use different method names.
                } catch (ReflectiveOperationException | RuntimeException error) {
                    Log.w(FocusCard.TAG, "MiLink ANC callback failed: " + name, error);
                }
            }
        }
    }

    // Port of HyperEars hookNoiseCommand for SDK clients that bypass setAncStateBlock.
    private void hookNoiseCommand(XposedModule module, Class<?> owner, String name, int mode) {
        hook(module, owner, name, int.class, chain -> {
            Bundle current = forDevice(chain.getArg(0));
            if (current == null) return chain.proceed();
            if (chain.getThisObject() != null) runtimeOwners.add(chain.getThisObject());
            return send(action(current, mode)) ? OPERATION_SUCCESS : 0;
        }, BluetoothDevice.class);
    }

    private void installDaliDisplay(Class<?> serviceInfo) {
        Class<?> host = type(loader, BRIDGE + "HeadsetServiceController");
        hook(module, host, "getBluetoothDeviceBattery", List.class, chain ->
                batteryForDisplay(chain.proceed(), forAddress(address(chain.getArg(0)))), serviceInfo);
        hook(module, host, "getBluetoothDeviceMode", int.class, chain -> {
            Bundle current = forAddress(address(chain.getArg(0)));
            int mode = current == null ? -1 : current.getInt("mode", -1);
            return supports(mode) ? daliCardMode(mode) : chain.proceed();
        }, serviceInfo);
    }

    private void installDaliBattery() {
        if (versionCode() != 180020012L) {
            Log.i(FocusCard.TAG, "MiLink: using stock battery on version " + versionCode());
            return;
        }
        Class<?> detail = type(loader, "com.miui.circulateplus.world.headset.HeadSetsDetail");
        if (detail == null) return;
        try {
            refreshNativeBattery = detail.getDeclaredMethod("S");
            refreshNativeBattery.setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(FocusCard.TAG, "MiLink: stock battery refresh unavailable", error);
            return;
        }
        hook(module, detail, "T", void.class, chain -> {
            Bundle current = cardState((View) chain.getThisObject());
            Object nativeLevels = chain.getArg(0);
            if (current == null || !(nativeLevels instanceof List<?>)) return chain.proceed();
            List<?> levels = (List<?>) nativeLevels;
            Object updated = batteryForDisplay(levels, current);
            return levels == updated ? chain.proceed() : chain.proceed(new Object[] {updated});
        }, List.class);
        hook(module, detail, "a0", void.class, chain -> {
            Object original = chain.proceed();
            View card = (View) chain.getThisObject();
            activeCard = new WeakReference<>(card);
            if (!mainHandler.hasCallbacks(pollBattery)) mainHandler.postDelayed(pollBattery, 400);
            return original;
        });
    }

    private static Object batteryForDisplay(Object original, Bundle current) {
        if (current == null || (original != null && !(original instanceof List<?>))) return original;
        List<?> stock = original == null ? java.util.Collections.emptyList() : (List<?>) original;
        List<?> display = MiLinkBattery.merge(stock, current.getIntArray("battery"),
                SystemClock.elapsedRealtime() - current.getLong("batteryAt", -1),
                current.getIntArray("batteryRetained"));
        return display == stock ? original : display;
    }

    private Bundle cardState(View card) {
        try {
            Object device = card.getClass().getMethod("getHeadsetDeviceInfo").invoke(card);
            Bundle current = forAddress(address(device));
            if (current != null) return current;
            return forAddress(address(card.getClass().getMethod("getHeadsetInfo").invoke(card)));
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(FocusCard.TAG, "MiLink: card device unavailable", error);
            return null;
        }
    }

    private void refreshCardBattery(View card) {
        try {
            refreshNativeBattery.invoke(card);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(FocusCard.TAG, "MiLink: stock battery refresh failed", error);
        }
    }

    private void pollBattery() {
        View card = activeCard.get();
        if (card == null || !card.isAttachedToWindow() || !card.isShown()
                || card.getWindowVisibility() != View.VISIBLE || card.getAlpha() <= 0f) return;
        Bundle current = cardState(card);
        if (current == null) return;
        if (SystemClock.elapsedRealtime() - current.getLong("batteryAt") > MiLinkBattery.MAX_AGE_MS) {
            refreshCardBattery(card);
        }
        if (send(current.getParcelable("batteryRequest", PendingIntent.class))) {
            mainHandler.postDelayed(pollBattery, BATTERY_POLL_MS);
        }
    }

    private void installDaliSettingsClick() {
        Class<?> detail = type(loader, "com.miui.circulateplus.world.headset.HeadSetsDetail");
        if (detail == null) return;
        // The click's small controller call can be inlined by the ROM's precompiled code.
        for (String name : new String[] {"F", "j"}) {
            try {
                module.deoptimize(detail.getDeclaredMethod(name, detail, View.class));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(FocusCard.TAG, "MiLink settings click could not be deoptimized: " + name, error);
            }
        }
        hook(module, detail, "F", void.class, chain -> {
            View card = (View) chain.getArg(0);
            try {
                if (detail.getMethod("getHeadsetController").invoke(card) == null) {
                    Object info = detail.getMethod("getHeadsetInfo").invoke(card);
                    if (!openDeviceSettings(card.getContext(), address(info))) {
                        Object device = detail.getMethod("getHeadsetDeviceInfo").invoke(card);
                        openDeviceSettings(card.getContext(), address(device));
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException error) {
                Log.w(FocusCard.TAG, "MiLink settings click fallback failed", error);
            }
            return chain.proceed();
        }, detail, View.class);
    }

    private boolean navigation(XposedModule module, ClassLoader loader, Class<?> serviceInfo,
            String owner, String method) {
        return hook(module, type(loader, BRIDGE + owner), method, CompletableFuture.class, chain -> {
            if (!openDeviceSettings(context, address(chain.getArg(0)))) return chain.proceed();
            return CompletableFuture.completedFuture(OPERATION_SUCCESS);
        }, serviceInfo);
    }

    private boolean openDeviceSettings(Context caller, String address) {
        if (caller == null || !FastConnectPopup.matchesAddress(address)) return false;
        try {
            Bundle current = forAddress(address);
            BluetoothDevice device = current == null ? null : current.getParcelable("device", BluetoothDevice.class);
            if (device == null) {
                BluetoothManager manager = caller.getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                if (adapter == null) return false;
                device = adapter.getRemoteDevice(address);
            }
            if (!isTarget(device)) return false;
            Intent intent = SettingsRows.nativeSettingsIntent(device);
            if (intent == null) return false;
            intent.setAction("miui.bluetooth.action.HEADSET_SETTINGS_PLUGIN");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            caller.startActivity(intent);
            Log.i(FocusCard.TAG, "MiLink requested Buds Bluetooth settings (01013A01)");
            return true;
        } catch (RuntimeException error) {
            Log.w(FocusCard.TAG, "MiLink could not start Buds Bluetooth settings", error);
            return false;
        }
    }

    private boolean admission(XposedModule module, Class<?> owner) {
        return hook(module, owner, "checkIsMiTWS", boolean.class, chain -> {
            Object stock = chain.proceed();
            return Boolean.TRUE.equals(stock) || isTarget(chain.getArg(0));
        }, BluetoothDevice.class);
    }

    private static boolean isTarget(Object value) {
        return value instanceof BluetoothDevice && FastConnectPopup.matchesDevice((BluetoothDevice) value);
    }

    private Bundle forDevice(Object value) {
        if (!(value instanceof BluetoothDevice)) return null;
        BluetoothDevice device = (BluetoothDevice) value;
        return FastConnectPopup.matchesDevice(device) ? forAddress(device.getAddress()) : null;
    }

    private Bundle forAddress(Object value) {
        return value instanceof String ? devices.get(EarbudAdapters.addressKey((String) value)) : null;
    }

    private static String address(Object value) {
        if (value == null) return null;
        for (String name : new String[] {"getAddress", "getMac", "component1"}) {
            try {
                Object address = value.getClass().getMethod(name).invoke(value);
                if (address instanceof String && ((String) address).indexOf(':') >= 0) return (String) address;
            } catch (ReflectiveOperationException ignored) { }
        }
        for (String name : new String[] {"deviceId", "address", "mac"}) {
            try {
                Field field = value.getClass().getDeclaredField(name);
                field.setAccessible(true);
                Object address = field.get(value);
                if (address instanceof String && ((String) address).indexOf(':') >= 0) return (String) address;
            } catch (ReflectiveOperationException ignored) { }
        }
        return null;
    }

    private static PendingIntent action(Bundle state, int mode) {
        Parcelable[] actions = state.getParcelableArray("actions", PendingIntent.class);
        return actions == null || actions.length != 4 ? null : (PendingIntent) actions[mode + 1];
    }

    private static boolean send(PendingIntent intent) {
        if (intent == null) return false;
        try {
            intent.send();
            return true;
        } catch (PendingIntent.CanceledException | RuntimeException error) {
            Log.w(FocusCard.TAG, "MiLink action failed", error);
            return false;
        }
    }

    private static Class<?> type(ClassLoader loader, String name) {
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError error) {
            Log.i(FocusCard.TAG, "MiLink class unavailable: " + name);
            return null;
        }
    }

    private static boolean hook(XposedModule module, Class<?> owner, String name, Class<?> result,
            io.github.libxposed.api.XposedInterface.Hooker callback, Class<?>... args) {
        if (owner == null) return false;
        try {
            Method method = owner.getDeclaredMethod(name, args);
            if (!result.isAssignableFrom(method.getReturnType())) return false;
            module.hook(method).intercept(callback);
            Log.i(FocusCard.TAG, "MiLink hooked " + owner.getSimpleName() + "." + name);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.i(FocusCard.TAG, "MiLink hook unavailable: " + owner.getSimpleName() + "." + name);
            return false;
        }
    }
}
