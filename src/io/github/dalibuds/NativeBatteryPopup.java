// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.KeyguardManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.AnimationDrawable;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.AlphaAnimation;
import android.view.animation.AnimationSet;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.ScaleAnimation;
import android.view.animation.TranslateAnimation;
import android.widget.ImageView;
import io.github.libxposed.api.XposedModule;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.WeakHashMap;

final class NativeBatteryPopup {
    private static final String PREFIX = "com.android.bluetooth.ble.app.fastconnect.";
    private static final String ACTIVITY = PREFIX + "MiuiFastConnectActivity";
    private static final String ACTION = "io.github.dalibuds.reconnect.SHOW_BATTERY";
    private static final String OEM_ACTION = "com.android.bluetooth.FAST_CONNECT_DEVICE";
    private static final String REQUEST_FILE = "dali-buds-battery-popup.request";
    private static final String NAME = EarbudAdapters.REDMI_BUDS_8_LITE.displayName();
    private static final String ID = EarbudAdapters.REDMI_BUDS_8_LITE.modelId();
    private static final long REQUEST_LIFETIME_MS = 5000;
    private static final int CONNECTED_LAYOUT = 3;
    private static final long PANEL_ENTER_MS = 320;

    // Accessed only by the UI thread of the Xiaomi Bluetooth UI process.
    private final WeakHashMap<Activity, Request> active = new WeakHashMap<>();
    private Class<?> controllerClass;

    static void launch(Context context, BluetoothDevice device, EarbudConnection.BatteryLevels levels)
            throws IOException {
        if (!FastConnectPopup.matchesDevice(device) || !isUnlocked(context)
                || !valid(levels.left) || !valid(levels.right) || !valid(levels.box)) return;

        Context storage = context.createDeviceProtectedStorageContext();
        String token = UUID.randomUUID().toString();
        String requestFile = requestFile(device.getAddress());
        try (DataOutputStream out = new DataOutputStream(storage.openFileOutput(requestFile, Context.MODE_PRIVATE))) {
            out.writeUTF(token);
            out.writeLong(SystemClock.elapsedRealtime());
            out.writeUTF(device.getAddress());
            out.writeByte(levels.left);
            out.writeByte(levels.right);
            out.writeByte(levels.box);
        }

        // Only the in-process hook converts this request to the OEM rendering contract.
        Intent intent = new Intent(ACTION).setClassName(FastConnectPopup.PACKAGE, ACTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("request_token", token).putExtra("request_address", device.getAddress());
        try {
            context.startActivity(intent);
            FastConnectPopup.recordStage(context, "Requested native battery popup for " + ID);
        } catch (RuntimeException error) {
            storage.deleteFile(requestFile);
            throw error;
        }
    }

    void watch(XposedModule module) {
        try {
            Method create = Instrumentation.class.getDeclaredMethod("callActivityOnCreate",
                    Activity.class, Bundle.class);
            module.hook(create).intercept(chain -> {
                Activity activity = (Activity) chain.getArg(0);
                if (!ACTIVITY.equals(activity.getClass().getName())
                        || !ACTION.equals(activity.getIntent().getAction())) return chain.proceed();
                try {
                    Request request = consume(activity);
                    if (request == null) return chain.proceed();
                    installControllerHooks(module, activity.getClass().getClassLoader());
                    active.put(activity, request);
                    byte[] data = rendererData(request.levels);
                    activity.getIntent().putExtra("headset_extra_data", new int[] {0, 3, 1, 1, 0})
                            .putExtra("headset_miui_data", data)
                            .putExtra("headset_adv_row_bytes", new byte[] {0})
                            .putExtra(BluetoothDevice.EXTRA_DEVICE, request.device)
                            .putExtra("device_name_over_write", NAME)
                            .putExtra("headset_addresses", new String[] {
                                    request.device.getAddress(), "00:00:00:00:00:00", NAME})
                            .setAction(OEM_ACTION);
                    FastConnectPopup.recordStage(activity, "Native popup authorized for " + ID);
                } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError error) {
                    FastConnectPopup.recordStage(activity, "Native popup setup failed: " + error);
                }
                return chain.proceed();
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            module.log(android.util.Log.WARN, "DaliBudsPopup", "Cannot install native popup activity hook", error);
        }
    }

    private void installControllerHooks(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> base = Class.forName(PREFIX + "MiuiFastConnectController", false, loader);
        if (base == controllerClass) return;
        Class<?> common = Class.forName(PREFIX + "MiuiControllerCommon", false, loader);
        Class<?> connection = Class.forName(PREFIX + "MiuiFastConnectController$MyServiceConnection", false, loader);
        Field context = field(base, "mActivityContext");
        Field info = field(base, "mHeadsetInfo");
        Field localName = field(base, "mDeviceNameForDialogLocal");
        Field view = field(base, "mView");
        Field buttons = field(base, "mButtonGroupLinearLayout");
        Field animateSuccess = field(base, "mCanRunSuccessAnimation");
        Method render = method(base, "modifyView", View.class, int.class, int.class, String.class);
        Method renderBattery = method(base, "setConnectSuccessLayoutDetail", View.class);
        Method parentPanel = method(base, "getParentPanel");
        Method pair = method(base, "startPairAndConnectLocal", long.class, boolean.class, boolean.class);
        Method parse = method(base, "parseIntentAdvData", Intent.class);
        Method suitable = method(common, "goToSuitableDialog");
        Method settingsClick = method(common, "goToSetUpApp");
        Method settingsEntry = method(common, "setUpAppStartActivity");
        Method broadcast = method(base, "sendConnectBroadCast", String.class);
        Field connectionOwner = field(connection, "this$0");
        Method connected = method(connection, "onServiceConnected", ComponentName.class, IBinder.class);
        Method disconnected = method(connection, "onServiceDisconnected", ComponentName.class);
        Method createController = method(base, "onActivityCreate");

        // Dali's ART can inline the controller calls into the native activity.
        module.deoptimize(createController);
        module.deoptimize(settingsClick);
        for (Method settings : new Method[] {settingsClick, settingsEntry}) {
            module.hook(settings).intercept(chain -> {
                Activity activity = (Activity) context.get(chain.getThisObject());
                Request request = active.get(activity);
                if (request == null) return chain.proceed();
                boolean opened = SettingsRows.openFromBatteryPopup(activity, request.device);
                FastConnectPopup.recordStage(activity, "Buds Settings opened from native popup=" + opened);
                if (opened) activity.finish();
                return null;
            });
        }
        module.hook(connected).intercept(chain ->
                active.containsKey(context.get(connectionOwner.get(chain.getThisObject()))) ? null : chain.proceed());
        module.hook(disconnected).intercept(chain ->
                active.containsKey(context.get(connectionOwner.get(chain.getThisObject()))) ? null : chain.proceed());

        module.hook(pair).intercept(chain ->
                active.containsKey(context.get(chain.getThisObject())) ? null : chain.proceed());
        module.hook(broadcast).intercept(chain ->
                active.containsKey(context.get(chain.getThisObject())) ? null : chain.proceed());
        module.hook(parse).intercept(chain -> {
            Object controller = chain.getThisObject();
            Request request = active.get(context.get(controller));
            if (request == null) return chain.proceed();
            Object headset = info.get(controller);
            Class<?> headsetClass = headset.getClass();
            String id = (String) headsetClass.getMethod("getDeviceId").invoke(headset);
            if (!ID.equals(id)) throw new IllegalStateException("Unexpected Xiaomi popup model " + id);
            localName.set(controller, NAME);
            headsetClass.getMethod("setBleDevice", BluetoothDevice.class).invoke(headset, request.device);
            headsetClass.getMethod("setCurrentDeviceAddress", String.class).invoke(headset, request.device.getAddress());
            headsetClass.getMethod("setPeerDeviceAddress", String.class).invoke(headset, "00:00:00:00:00:00");
            headsetClass.getMethod("setCurrentConnectState", int.class).invoke(headset, 2);
            headsetClass.getMethod("setCurrentDeviceBonded", boolean.class).invoke(headset, true);
            headsetClass.getMethod("setTwsConnected", boolean.class).invoke(headset, true);
            applyBattery(headset, request.levels);
            return null;
        });
        module.hook(suitable).intercept(chain -> {
            Object controller = chain.getThisObject();
            Activity activity = (Activity) context.get(controller);
            Request request = active.get(activity);
            if (request == null) return chain.proceed();
            Object headset = info.get(controller);
            applyBattery(headset, request.levels);
            View layout = (View) view.get(controller);
            if (layout == null) {
                activity.finish();
                FastConnectPopup.recordStage(activity, "Native popup has no Xiaomi layout");
                return null;
            }
            animateSuccess.setBoolean(controller, true);
            render.invoke(controller, layout, CONNECTED_LAYOUT, -1, NAME);
            renderBattery.invoke(controller, layout);
            View buttonGroup = (View) buttons.get(controller);
            if (buttonGroup != null) buttonGroup.setVisibility(View.GONE);
            if (!request.entranceScheduled) {
                request.entranceScheduled = true;
                View panel = (View) parentPanel.invoke(controller);
                animatePopup(activity, panel == null ? layout : panel, layout, base.getClassLoader());
            }
            FastConnectPopup.recordStage(activity, "Native Xiaomi battery layout reached for " + ID
                    + ": " + request.levels);
            layout.postDelayed(activity::finish, REQUEST_LIFETIME_MS);
            return null;
        });
        controllerClass = base;
    }

    private static void animatePopup(Activity activity, View panel, View layout, ClassLoader loader) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        layout.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                layout.getViewTreeObserver().removeOnPreDrawListener(this);
                if (activity.isFinishing()) return true;
                float distance = 36 * activity.getResources().getDisplayMetrics().density;
                AnimationSet entrance = new AnimationSet(true);
                entrance.addAnimation(new TranslateAnimation(0, 0, distance, 0));
                entrance.addAnimation(new AlphaAnimation(0, 1));
                entrance.setInterpolator(new DecelerateInterpolator(1.6f));
                entrance.setDuration(PANEL_ENTER_MS);
                panel.startAnimation(entrance);

                View hero = findNativeView(layout, loader, "imageViewFindHeadset");
                if (hero instanceof ImageView && hero.isShown()
                        && ((ImageView) hero).getDrawable() instanceof AnimationDrawable) {
                    AnimationDrawable stock = (AnimationDrawable) ((ImageView) hero).getDrawable();
                    if (stock.getNumberOfFrames() > 1) {
                        stock.stop();
                        stock.start();
                        FastConnectPopup.recordStage(activity, "Native Xiaomi popup entrance with stock image frames");
                        return true;
                    }
                }
                animateStaticArtwork(findNativeView(layout, loader, "imageViewHeadset"));
                animateStaticArtwork(findNativeView(layout, loader, "imageViewBox"));
                FastConnectPopup.recordStage(activity, "Native Xiaomi popup entrance with static artwork");
                return true;
            }
        });
    }

    private static View findNativeView(View layout, ClassLoader loader, String name) {
        try {
            Class<?> ids = Class.forName("com.xiaomi.bluetooth.peripheral.R$id", false, loader);
            return layout.findViewById(ids.getField(name).getInt(null));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            return null;
        }
    }

    private static void animateStaticArtwork(View artwork) {
        if (artwork == null || !artwork.isShown()) return;
        AnimationSet reveal = new AnimationSet(true);
        reveal.addAnimation(new AlphaAnimation(0, 1));
        reveal.addAnimation(new ScaleAnimation(0.94f, 1, 0.94f, 1,
                ScaleAnimation.RELATIVE_TO_SELF, 0.5f, ScaleAnimation.RELATIVE_TO_SELF, 0.5f));
        reveal.setInterpolator(new DecelerateInterpolator());
        reveal.setStartOffset(65);
        reveal.setDuration(PANEL_ENTER_MS);
        artwork.startAnimation(reveal);
    }

    private static void applyBattery(Object headset, EarbudConnection.BatteryLevels levels)
            throws ReflectiveOperationException {
        Class<?> type = headset.getClass();
        type.getMethod("setTwsHeadset", boolean.class).invoke(headset, true);
        type.getMethod("setLeftConnected", boolean.class).invoke(headset, true);
        type.getMethod("setRightConnected", boolean.class).invoke(headset, true);
        setBattery(type, headset, "Left", levels.left);
        setBattery(type, headset, "Right", levels.right);
        setBattery(type, headset, "Box", levels.box);
    }

    private static void setBattery(Class<?> type, Object target, String slot, int value)
            throws ReflectiveOperationException {
        type.getMethod("setBattery" + slot + "Percent", int.class).invoke(target, value);
    }

    // Local V1 rendering data for the existing popup. Never submitted to the BLE scanner.
    static byte[] rendererData(EarbudConnection.BatteryLevels levels) {
        byte[] data = new byte[24];
        data[0] = 0x16;
        data[1] = 0x01;
        data[2] = 0x3a;
        data[3] = 0x02;
        data[4] = 0x40;
        data[5] = (byte) levels.left;
        data[6] = (byte) levels.right;
        data[7] = (byte) levels.box;
        return data;
    }

    private static Request consume(Activity activity) throws IOException {
        String requestedToken = activity.getIntent().getStringExtra("request_token");
        String requestedAddress = activity.getIntent().getStringExtra("request_address");
        if (requestedToken == null || !BluetoothAdapter.checkBluetoothAddress(requestedAddress)
                || EarbudAdapters.forAddress(requestedAddress) == null || !isUnlocked(activity)) return null;
        String requestFile = requestFile(requestedAddress);
        Context storage = activity.createDeviceProtectedStorageContext();
        try (DataInputStream input = new DataInputStream(storage.openFileInput(requestFile))) {
            if (!requestedToken.equals(input.readUTF())) return null;
            long age = SystemClock.elapsedRealtime() - input.readLong();
            String address = input.readUTF();
            EarbudConnection.BatteryLevels levels = new EarbudConnection.BatteryLevels(
                    input.readUnsignedByte(), input.readUnsignedByte(), input.readUnsignedByte());
            storage.deleteFile(requestFile);
            if (age < 0 || age > REQUEST_LIFETIME_MS || !requestedAddress.equalsIgnoreCase(address)
                    || !valid(levels.left) || !valid(levels.right) || !valid(levels.box)) return null;
            BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) return null;
            BluetoothDevice device = adapter.getRemoteDevice(address);
            return FastConnectPopup.matchesDevice(device) ? new Request(device, levels) : null;
        }
    }

    private static String requestFile(String address) {
        return REQUEST_FILE + "." + EarbudAdapters.addressKey(address).replace(':', '_');
    }

    private static boolean valid(int battery) {
        return battery >= 0 && battery <= 255 && (battery & 127) <= 100;
    }

    static boolean isUnlocked(Context context) {
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        PowerManager power = context.getSystemService(PowerManager.class);
        return keyguard != null && !keyguard.isKeyguardLocked() && power != null && power.isInteractive();
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters)
            throws ReflectiveOperationException {
        Method method = owner.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static final class Request {
        final BluetoothDevice device;
        final EarbudConnection.BatteryLevels levels;
        boolean entranceScheduled;

        Request(BluetoothDevice device, EarbudConnection.BatteryLevels levels) {
            this.device = device;
            this.levels = levels;
        }
    }
}
