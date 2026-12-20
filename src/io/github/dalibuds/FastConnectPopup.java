// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.app.KeyguardManager;
import android.app.Service;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

final class FastConnectPopup {
    static final String PACKAGE = "com.xiaomi.bluetooth";
    private static final String TAG = "DaliBudsPopup";
    private static final String PREFIX = "com.android.bluetooth.ble.app.fastconnect.";
    private static final String SERVICE = PREFIX + "MiuiFastConnectService";
    private static final String SPLIT_LOADER = "com.iqiyi.android.qigsaw.core.splitload.SplitDexClassLoader";
    private static final long RECONNECT_WINDOW_MS = 10000;
    private static final int MAX_BATTERY_ATTEMPTS = 3;
    private static final long BATTERY_PROBE_TIMEOUT_MS = 2500;
    private static final long SURFACE_COMMAND_TIMEOUT_MS = 4500;
    private static final int MSG_START_BLE_SCAN = 2;
    private static final int MSG_BLE_SCAN_RESULT = 17;
    private static final int MSG_SHOW_MIUI_NOTIFICATION_STATEBAR = 33;
    private static final int V1_STATE_BYTE = 4;
    private static final int V1_CONNECTED_BIT = 4;

    private final ThreadLocal<Object> precheckedAdvertisement = new ThreadLocal<>();
    private final ScheduledExecutorService batteryDeadline = Executors.newSingleThreadScheduledExecutor();
    private volatile Class<?> hookedService;
    private boolean watchingSplitLoader;
    private volatile Application bluetoothApp;
    private final SmartConnectionScene scene = new SmartConnectionScene();
    private volatile ConnectionPresentation presentation = ConnectionPresentation.BOTH;
    private boolean focusEnabled = true;
    private static final String SURFACE_ACTION = "io.github.dalibuds.NOISE.";
    private static final int READ_SURFACE_STATUS = -3;
    private static final int READ_SURFACE_ANC = -2;
    private final Map<String, DeviceSession> sessions = new HashMap<>();
    private Handler xiaomiAncWorker;

    private synchronized DeviceSession findSession(BluetoothDevice device) {
        return EarbudAdapters.forDevice(device) == null ? null : findSession(device.getAddress());
    }

    private synchronized DeviceSession findSession(String address) {
        return sessions.get(EarbudAdapters.addressKey(address));
    }

    private synchronized DeviceSession singleReconnectSession() {
        DeviceSession current = null;
        for (DeviceSession candidate : sessions.values()) {
            if (!canShow(candidate)) continue;
            if (current != null) return null;
            current = candidate;
        }
        return current;
    }

    void tryInstall(XposedModule module, ClassLoader loader) {
        module.log(Log.INFO, TAG, "Xiaomi Bluetooth package ready");
        watchIslandBattery(module, loader);
        watchSplitLoader(module, loader);
        resolveService(module, loader);
    }

    private void watchIslandBattery(XposedModule module, ClassLoader loader) {
        try {
            Class<?> notification = Class.forName("com.android.bluetooth.ble.app.MiuiBluetoothNotification",
                    false, loader);
            Method toast = notification.getDeclaredMethod("handleShowConnectedToast", int.class, int.class,
                    int.class, int.class, BluetoothDevice.class, String.class);
            module.hook(toast).intercept(chain -> {
                BluetoothDevice device = (BluetoothDevice) chain.getArg(4);
                DeviceSession deviceSession = findSession(device);
                EarbudAdapter adapter = deviceSession == null ? EarbudAdapters.forDevice(device) : deviceSession.adapter;
                if (adapter == null || !adapter.matchesModel(chain.getArg(5))) return chain.proceed();
                if (suppressStockIsland(deviceSession) && toast.getReturnType() == void.class) return null;
                if (deviceSession == null) return chain.proceed();
                int right = (Integer) chain.getArg(2);
                int replacement = islandRightBattery(deviceSession, (Integer) chain.getArg(1), right);
                if (replacement == right) return chain.proceed();
                return chain.proceed(new Object[] {
                        chain.getArg(0), chain.getArg(1), replacement, chain.getArg(3),
                        chain.getArg(4), chain.getArg(5)
                });
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            module.log(Log.WARN, TAG, "Cannot inspect Xiaomi island battery input", error);
        }
    }

    private synchronized boolean suppressStockIsland(DeviceSession session) {
        if (session == null) return !resolvePresentation(null).allowsIsland();
        // Keep the normal in-use battery hint after our connection Island closes.
        if (!isReconnectWindow(session)) return !presentation.resolve(false).allowsIsland();
        revisitSmartScene(session);
        if (!session.presentation.allowsIsland()) return true;
        if (session.connectionIslandAt >= 0) {
            return SystemClock.elapsedRealtime() - session.connectionIslandAt < ConnectionIsland.DISPLAY_MS;
        }
        // Leave the first connection hint to the profile event that confirms the audio session.
        return !hasConnectedProfile(session);
    }

    private synchronized int islandRightBattery(DeviceSession deviceSession, int stockLeft, int stockRight) {
        if (deviceSession == null || deviceSession.reconnectAt < 0
                || SystemClock.elapsedRealtime() - deviceSession.reconnectAt >= RECONNECT_WINDOW_MS) {
            return stockRight;
        }
        trace(deviceSession, "HyperIsland input: left=" + stockLeft + ", right=" + stockRight
                + ", direct right=" + deviceSession.measuredRightPercent);
        if (deviceSession.measuredRightPercent > 0 && (stockRight <= 0 || stockRight > 100)) {
            trace(deviceSession, "HyperIsland supplied verified right battery=" + deviceSession.measuredRightPercent);
            return deviceSession.measuredRightPercent;
        }
        return stockRight;
    }

    private void resolveService(XposedModule module, ClassLoader loader) {
        try {
            hookService(module, Class.forName(SERVICE, false, loader));
        } catch (ClassNotFoundException | LinkageError ignored) {
            Log.i(TAG, "Waiting for Xiaomi Fast Connect split");
        }
    }

    private synchronized void watchSplitLoader(XposedModule module, ClassLoader loader) {
        if (watchingSplitLoader) return;
        try {
            Class<?> splitLoader = Class.forName(SPLIT_LOADER, false, loader);
            Method loadOwnClass = splitLoader.getDeclaredMethod("loadClassItself", String.class);
            Method findClass = splitLoader.getDeclaredMethod("findClass", String.class);
            for (Method method : new Method[] {loadOwnClass, findClass}) {
                module.hook(method).intercept(chain -> {
                    Object loaded = chain.proceed();
                    if (SERVICE.equals(chain.getArg(0)) && loaded instanceof Class<?>) {
                        if (bluetoothApp != null) recordStage(bluetoothApp, "Qigsaw resolved Fast Connect");
                        hookService(module, (Class<?>) loaded);
                    }
                    return loaded;
                });
            }
            watchingSplitLoader = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            if (bluetoothApp != null) recordStage(bluetoothApp, "Qigsaw watch failed: " + error);
            module.log(Log.WARN, TAG, "Cannot watch Qigsaw split classes", error);
        }
    }

    void watchProcess(XposedModule module) {
        try {
            Method createApp = Instrumentation.class.getDeclaredMethod("callApplicationOnCreate", Application.class);
            module.hook(createApp).intercept(chain -> {
                Application app = (Application) chain.getArg(0);
                if (!PACKAGE.equals(app.getPackageName())) return chain.proceed();
                bluetoothApp = app;
                recordStage(app, "Bluetooth application created");
                watchSplitLoader(module, app.getClassLoader());
                if (watchingSplitLoader) recordStage(app, "Qigsaw class loader hooks installed");
                Object result = chain.proceed();
                try {
                    watchSurfaceActions(app);
                    BudsStateProvider.call(app, "clear", null);
                } catch (RuntimeException error) {
                    Log.w(FocusCard.TAG, "Surface startup failed", error);
                }
                watchConnectionBroadcasts(app);
                resolveService(module, app.getClassLoader());
                BudsStateProvider.call(app, "ready", null);
                try {
                    watchSurfaceOptions(app);
                } catch (RuntimeException error) {
                    Log.w(TAG, "Could not observe EarBuds Global options", error);
                }
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            module.log(Log.WARN, TAG, "Cannot watch Bluetooth application startup", error);
        }
        try {
            for (Method attach : Service.class.getDeclaredMethods()) {
                if (!"attach".equals(attach.getName()) || attach.getParameterCount() == 0
                        || attach.getParameterTypes()[0] != Context.class) continue;
                module.hook(attach).intercept(chain -> {
                    Object service = chain.getThisObject();
                    if (SERVICE.equals(service.getClass().getName())) {
                        Context context = (Context) chain.getArg(0);
                        recordStage(context, "Fast Connect attach entered");
                        boolean installed = hookService(module, service.getClass());
                        recordStage(context, installed ? "Fast Connect hooks installed" : "Fast Connect hook setup failed");
                    }
                    return chain.proceed();
                });
                break;
            }
        } catch (RuntimeException | LinkageError error) {
            module.log(Log.WARN, TAG, "Cannot watch Service.attach", error);
        }
        watchFactory(module);
    }

    private void watchConnectionBroadcasts(Application app) {
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                try {
                    onProfileState(intent);
                } catch (RuntimeException error) {
                    recordStage(app, "Android Bluetooth event failed: " + error.getClass().getSimpleName());
                }
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                app.registerReceiver(receiver, filter);
            }
            recordStage(app, "Android ACL/A2DP/HFP receiver registered");
        } catch (RuntimeException error) {
            recordStage(app, "Android connection receiver unavailable: " + error);
        }
    }

    private void watchFactory(XposedModule module) {
        try {
            Method factory = AppComponentFactory.class.getDeclaredMethod(
                    "instantiateService", ClassLoader.class, String.class, Intent.class);
            module.hook(factory).intercept(chain -> {
                Object service = chain.proceed();
                if (service != null && SERVICE.equals(service.getClass().getName())) {
                    hookService(module, service.getClass());
                }
                return service;
            });
            Log.i(TAG, "Waiting for Xiaomi Fast Connect split");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(TAG, "Unable to watch Fast Connect service creation", error);
        }
    }

    private synchronized boolean hookService(XposedModule module, Class<?> service) {
        if (hookedService == service) return true;
        try {
            ClassLoader loader = service.getClassLoader();
            Class<?> listener = Class.forName(SERVICE + "$BroadcastActionListener", false, loader);
            Class<?> machine = Class.forName(PREFIX + "MiuiFastConnectStateMachine", false, loader);
            Class<?> adv = Class.forName(PREFIX + "MiuiAdvDataInfoV2", false, loader);
            Field currentAdv = machine.getDeclaredField("mCurrentAdvDataInfo");
            currentAdv.setAccessible(true);
            Field currentAddress = service.getDeclaredField("mCurrentDeviceAddress");
            currentAddress.setAccessible(true);
            Method machineDevice = machine.getMethod("getmCurrentDevice");
            Method advertisementId = adv.getMethod("getDeviceId");
            Method advertisementAddress = adv.getMethod("getMacAddress");
            Method advertisementClosed = adv.getMethod("isBoxClose");
            Method getDeviceId = service.getMethod("getDeviceId", int.class, byte[].class);
            Method receive = listener.getDeclaredMethod("onReceive", Context.class, Intent.class);
            Method v1Precheck = service.getDeclaredMethod("preCheckStartProductActivity", byte[].class);
            Method v2Precheck = machine.getDeclaredMethod("preCheckStartProductActivity");
            Method isConnected = adv.getDeclaredMethod("isDeviceConnected");
            Method startV1 = service.getDeclaredMethod("startProductActivity", BluetoothDevice.class,
                    byte[].class, byte[].class, int.class, int.class, ScanResult.class);
            Method startV2 = machine.getDeclaredMethod("startProductActivity",
                    int.class, String.class, ScanResult.class);
            Method serviceCreate = service.getDeclaredMethod("onCreate");
            Method serviceStart = service.getDeclaredMethod("onStartCommand", Intent.class, int.class, int.class);
            Method allowLaunch = service.getMethod(
                    "checkStartActivity", BluetoothDevice.class, boolean.class, boolean.class);
            Method distance = service.getMethod("evaluatePopupDistance", int.class, int.class, String.class);
            Class<?> helper = Class.forName(PREFIX + "MiuiFastConnectFakeReconnect", false, loader);
            Method reconnectProfile = helper.getDeclaredMethod("getSupportATDeviceId", String.class, Context.class);
            reconnectProfile.setAccessible(true);
            Field excludedIds = service.getDeclaredField("mExcludeDeviceId");
            excludedIds.setAccessible(true);

            watchNotificationHandler(module, service, getDeviceId, reconnectProfile, excludedIds);

            module.hook(service.getMethod("checkAdvData", byte[].class, int.class)).intercept(chain -> {
                Object result = chain.proceed();
                byte[] packet = (byte[]) chain.getArg(0);
                int version = (Integer) chain.getArg(1);
                DeviceSession deviceSession = singleReconnectSession();
                if (canShow(deviceSession) && matchesPacket(getDeviceId, chain.getThisObject(), packet, version, deviceSession.adapter)) {
                    trace(deviceSession, "OEM Buds V" + version + " advertisement check passed=" + result);
                }
                return result;
            });
            module.hook(receive).intercept(chain -> {
                try {
                    onProfileState((Intent) chain.getArg(1));
                } catch (RuntimeException error) {
                    Log.w(TAG, "Could not read headset connection event", error);
                }
                return chain.proceed();
            });
            module.hook(allowLaunch).intercept(chain -> {
                Object result = chain.proceed();
                DeviceSession deviceSession = findSession((BluetoothDevice) chain.getArg(0));
                if (canShow(deviceSession)) {
                    trace(deviceSession, "Native popup launch gate allowed=" + result);
                }
                return result;
            });
            module.hook(distance).intercept(chain -> {
                Object result = chain.proceed();
                DeviceSession deviceSession = findSession((String) chain.getArg(2));
                if (canShow(deviceSession)) {
                    trace(deviceSession, "Native distance check allowed=" + result);
                }
                return result;
            });
            module.hook(helper.getMethod("checkAndSendAtEvent", BluetoothDevice.class, service)).intercept(chain -> {
                DeviceSession deviceSession = findSession((BluetoothDevice) chain.getArg(0));
                if (canShow(deviceSession)) {
                    try {
                        Context runningService = (Context) chain.getArg(1);
                        String profile = (String) reconnectProfile.invoke(null, ((BluetoothDevice) chain.getArg(0)).getAddress(), runningService);
                        String[] excluded = (String[]) excludedIds.get(runningService);
                        trace(deviceSession, "Stock reconnect profile=" + (profile != null && !profile.isEmpty())
                                + ", device exclusion=" + isDeviceExcluded(excluded, deviceSession.adapter));
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        trace(deviceSession, "Stock reconnect profile inspection failed: " + error.getClass().getSimpleName());
                    }
                }
                return chain.proceed();
            });
            module.hook(v1Precheck).intercept(chain -> {
                byte[] packet = (byte[]) chain.getArg(0);
                DeviceSession deviceSession;
                try {
                    deviceSession = findSession((String) currentAddress.get(chain.getThisObject()));
                } catch (IllegalAccessException error) {
                    Log.w(TAG, "Could not match V1 advertisement to the bonded headset", error);
                    return chain.proceed();
                }
                if (!canShowPopup(deviceSession) || !matchesPacket(getDeviceId, chain.getThisObject(),
                        packet, 1, deviceSession.adapter)) return chain.proceed();
                if ((packet[V1_STATE_BYTE] & V1_CONNECTED_BIT) == 0) {
                    Object result = chain.proceed();
                    trace(deviceSession, "Native V1 case precheck allowed=" + result);
                    return result;
                }
                // Change only what this precheck sees. The renderer receives the real packet and battery.
                byte[] checkPacket = packet.clone();
                checkPacket[V1_STATE_BYTE] &= ~V1_CONNECTED_BIT;
                Object result = chain.proceed(new Object[] {checkPacket});
                trace(deviceSession, "Native V1 reconnect precheck allowed=" + result);
                return result;
            });
            module.hook(v2Precheck).intercept(chain -> {
                Object packet = null;
                DeviceSession deviceSession = null;
                try {
                    packet = currentAdv.get(chain.getThisObject());
                    if (packet != null) {
                        deviceSession = findSession((String) advertisementAddress.invoke(packet));
                        if (deviceSession == null) {
                            deviceSession = findSession((BluetoothDevice) machineDevice.invoke(chain.getThisObject()));
                        }
                        if (canShowPopup(deviceSession)
                                && deviceSession.adapter.matchesModel(advertisementId.invoke(packet))) {
                            trace(deviceSession, "Native V2 advertisement received, case closed="
                                    + advertisementClosed.invoke(packet));
                        } else {
                            packet = null;
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException error) {
                    Log.w(TAG, "Could not read Fast Connect advertisement", error);
                    packet = null;
                }
                if (packet == null) return chain.proceed();
                precheckedAdvertisement.set(packet);
                try {
                    Object result = chain.proceed();
                    trace(deviceSession, "Native V2 reconnect precheck allowed=" + result);
                    return result;
                } finally {
                    precheckedAdvertisement.remove();
                }
            });
            module.hook(isConnected).intercept(chain -> {
                if (precheckedAdvertisement.get() == chain.getThisObject()) {
                    return false;
                }
                return chain.proceed();
            });
            module.hook(startV1).intercept(chain -> {
                BluetoothDevice device = (BluetoothDevice) chain.getArg(0);
                DeviceSession deviceSession = findSession(device);
                boolean target = deviceSession != null && matchesPacket(
                        getDeviceId, chain.getThisObject(), (byte[]) chain.getArg(1), 1, deviceSession.adapter);
                if (target && blockStockPopup(deviceSession) && startV1.getReturnType() == boolean.class) return false;
                Object result = chain.proceed();
                if (target) {
                    trace(deviceSession, "Native V1 startProductActivity returned=" + result);
                    if (Boolean.TRUE.equals(result)) markPopupStarted(deviceSession);
                }
                return result;
            });
            module.hook(startV2).intercept(chain -> {
                DeviceSession deviceSession = null;
                try {
                    deviceSession = findSession((BluetoothDevice) machineDevice.invoke(chain.getThisObject()));
                } catch (ReflectiveOperationException | RuntimeException error) {
                    Log.w(TAG, "Could not read Fast Connect device for popup tracking", error);
                }
                if (deviceSession != null && blockStockPopup(deviceSession)
                        && startV2.getReturnType() == boolean.class) return false;
                Object result = chain.proceed();
                if (deviceSession != null) {
                    trace(deviceSession, "Native V2 startProductActivity returned=" + result);
                    if (Boolean.TRUE.equals(result)) markPopupStarted(deviceSession);
                }
                return result;
            });
            module.hook(serviceCreate).intercept(chain -> {
                Object result = chain.proceed();
                recordStage((Context) chain.getThisObject(), "Fast Connect onCreate completed");
                return result;
            });
            module.hook(serviceStart).intercept(chain -> {
                Object result = chain.proceed();
                recordStage((Context) chain.getThisObject(), "Fast Connect onStartCommand completed");
                return result;
            });
            hookedService = service;
            if (bluetoothApp != null) recordStage(bluetoothApp, "Fast Connect hooks installed");
            Log.i(TAG, "Fast Connect reconnect hooks installed");
            module.log(Log.INFO, TAG, "Fast Connect reconnect hooks installed");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            if (bluetoothApp != null) recordStage(bluetoothApp, "Fast Connect hook setup failed: " + error);
            module.log(Log.WARN, TAG, "Fast Connect split is unavailable or incompatible", error);
            return false;
        }
    }

    private void watchNotificationHandler(XposedModule module, Class<?> service, Method getDeviceId,
            Method reconnectProfile, Field excludedIds) {
        try {
            Class<?> handler = Class.forName(SERVICE + "$ServiceMessageHandler", false, service.getClassLoader());
            Field owner = handler.getDeclaredField("this$0");
            owner.setAccessible(true);
            Method getV1 = service.getDeclaredMethod("getAdvData", ScanResult.class);
            getV1.setAccessible(true);
            Method getV2 = service.getDeclaredMethod("getServiceAssembleAdvData", ScanResult.class);
            getV2.setAccessible(true);
            module.hook(handler.getDeclaredMethod("handleMessage", Message.class)).intercept(chain -> {
                Message message = (Message) chain.getArg(0);
                BluetoothDevice eventDevice = message.obj instanceof BluetoothDevice
                        ? (BluetoothDevice) message.obj : null;
                DeviceSession deviceSession = eventDevice == null
                        ? singleReconnectSession() : findSession(eventDevice);
                if (canShow(deviceSession)) {
                    if (message.what == MSG_START_BLE_SCAN) trace(deviceSession, "OEM scan handler entered");
                    try {
                        if (message.what == MSG_BLE_SCAN_RESULT && message.obj instanceof ScanResult) {
                            trace(deviceSession, "OEM BLE callback delivered a scan result");
                            Object instance = owner.get(chain.getThisObject());
                            ScanResult scan = (ScanResult) message.obj;
                            byte[] packet = (byte[]) getV1.invoke(instance, scan);
                            if (matchesPacket(getDeviceId, instance, packet, 1, deviceSession.adapter)) {
                                trace(deviceSession, "Buds V1 advertisement recognized");
                            }
                            if (matchesPacket(getDeviceId, instance, (byte[]) getV2.invoke(instance, scan), 2, deviceSession.adapter)) {
                                trace(deviceSession, "Buds V2 advertisement recognized");
                            }
                        }
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        trace(deviceSession, "OEM BLE advertisement inspection failed: " + error.getClass().getSimpleName());
                    }
                }
                // Xiaomi may populate its AT profile while handling this notification.
                Object result = chain.proceed();
                if (canShow(deviceSession) && message.what == MSG_SHOW_MIUI_NOTIFICATION_STATEBAR
                        && message.obj instanceof BluetoothDevice
                        && matchesDevice((BluetoothDevice) message.obj)) {
                    trace(deviceSession, "OEM reconnect notification entered");
                    try {
                        Context instance = (Context) owner.get(chain.getThisObject());
                        String profile = (String) reconnectProfile.invoke(null, eventDevice.getAddress(), instance);
                        trace(deviceSession, "Stock AT reconnect profile after notification="
                                + (profile != null && !profile.isEmpty())
                                + ", device exclusion=" + isDeviceExcluded((String[]) excludedIds.get(instance), deviceSession.adapter));
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        trace(deviceSession, "Stock AT reconnect inspection failed: " + error.getClass().getSimpleName());
                    }
                }
                return result;
            });
            if (bluetoothApp != null) recordStage(bluetoothApp, "OEM scan and notification hooks installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            module.log(Log.WARN, TAG, "Cannot watch OEM scan and notifications", error);
            if (bluetoothApp != null) recordStage(bluetoothApp, "OEM message hook unavailable: " + error);
        }
    }

    private void requestNativeScan(DeviceSession deviceSession, BluetoothDevice device) {
        Class<?> serviceClass = hookedService;
        if (deviceSession.nativeScanRequested || !canShowPopup(deviceSession)) return;
        if (serviceClass == null) {
            trace(deviceSession, "Native scan waiting for Fast Connect class");
            return;
        }
        try {
            Object service = serviceClass.getMethod("getInstance").invoke(null);
            if (service == null) {
                trace(deviceSession, "Native scan waiting for Fast Connect service instance");
                startMissingService(deviceSession, device);
                return;
            }
            Handler handler = (Handler) serviceField(service, "mHandler");
            if (handler == null) {
                trace(deviceSession, "Native scan waiting for Fast Connect handler");
                return;
            }
            long window = deviceSession.reconnectAt;
            if (!handler.post(() -> startNativeScan(deviceSession, service, device, window))) {
                trace(deviceSession, "Fast Connect handler rejected scan request");
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            trace(deviceSession, "Native scan lookup failed: " + error);
        }
    }

    private void startMissingService(DeviceSession deviceSession, BluetoothDevice device) throws ReflectiveOperationException {
        Application app = bluetoothApp;
        if (deviceSession.serviceStartRequested || app == null) return;
        KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        PowerManager power = app.getSystemService(PowerManager.class);
        if (keyguard == null || keyguard.isKeyguardLocked() || power == null || !power.isInteractive()) {
            trace(deviceSession, "Fast Connect service start skipped: screen off or locked");
            return;
        }
        BluetoothManager bluetooth = app.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetooth == null ? null : bluetooth.getAdapter();
        if (adapter == null || adapter.getState() != BluetoothAdapter.STATE_ON) {
            trace(deviceSession, "Fast Connect service start skipped: Bluetooth not on");
            return;
        }
        Method property = Class.forName("android.os.SystemProperties")
                .getMethod("getBoolean", String.class, boolean.class);
        if (Boolean.TRUE.equals(property.invoke(null, "persist.bluetooth.disablemifastconnect", false))) {
            trace(deviceSession, "Fast Connect service start skipped: disabled by system property");
            return;
        }
        deviceSession.serviceStartRequested = true;
        ComponentName component = app.startService(new Intent().setClassName(PACKAGE, SERVICE));
        trace(deviceSession, "Android Fast Connect service start accepted=" + (component != null));
        if (component == null) return;
        long window = deviceSession.reconnectAt;
        Handler main = new Handler(app.getMainLooper());
        for (long delay : new long[] {150, 500, 1200, 2500}) {
            main.postDelayed(() -> retryNativeScan(deviceSession, device, window, delay == 2500), delay);
        }
    }

    private synchronized void retryNativeScan(DeviceSession deviceSession, BluetoothDevice device, long window, boolean lastAttempt) {
        if (window != deviceSession.reconnectAt || deviceSession.nativeScanRequested
                || !canShowPopup(deviceSession)) return;
        if (lastAttempt) trace(deviceSession, "Final Fast Connect readiness retry");
        requestNativeScan(deviceSession, device);
    }

    private synchronized void startNativeScan(DeviceSession deviceSession, Object service, BluetoothDevice device, long window) {
        if (window != deviceSession.reconnectAt || deviceSession.nativeScanRequested
                || !canShowPopup(deviceSession)) return;
        try {
            Class<?> serviceClass = service.getClass();
            String id = (String) serviceClass.getMethod("getCachedDeviceId", String.class)
                    .invoke(service, device.getAddress());
            if (id != null && !id.isEmpty() && !deviceSession.adapter.matchesModel(id)) {
                trace(deviceSession, "Native scan skipped: bonded device has another cached model");
                return;
            }
            boolean unlocked = (Boolean) serviceField(service, "mScreenUnlock");
            boolean disabled = (Boolean) serviceField(service, "mDisableFastConnect");
            boolean scanning = (Boolean) serviceField(service, "mScanning");
            boolean transferring = (Boolean) serviceField(service, "mTransferring");
            boolean started = (Integer) serviceField(service, "mStartId") != -1;
            trace(deviceSession, "Fast Connect state: unlocked=" + unlocked + ", disabled=" + disabled
                    + ", scanning=" + scanning + ", transferring=" + transferring + ", started=" + started);
            if (!unlocked || disabled || transferring || !started) return;
            Method dialogShown = serviceClass.getDeclaredMethod("checkAlreadyShowFastConnectDialog", BluetoothDevice.class);
            dialogShown.setAccessible(true);
            if (Boolean.TRUE.equals(dialogShown.invoke(service, device))) {
                trace(deviceSession, "Native scan skipped: Xiaomi already showed the dialog");
                return;
            }
            if (scanning) {
                trace(deviceSession, "OEM BLE scan already running");
            } else {
                serviceClass.getMethod("startBleScan", long.class).invoke(service, 0L);
                trace(deviceSession, "Android reconnect requested OEM BLE scan");
            }
            deviceSession.nativeScanRequested = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            trace(deviceSession, "Native scan request failed: " + error);
        }
    }

    private static Object serviceField(Object service, String name) throws ReflectiveOperationException {
        Field field = service.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(service);
    }

    static void recordStage(Context context, String stage) {
        try (FileOutputStream out = context.createDeviceProtectedStorageContext()
                .openFileOutput("dali-buds-popup-0.53.txt", Context.MODE_APPEND)) {
            String marker = "0.53 pid=" + android.os.Process.myPid() + " " + stage + "\n";
            out.write(marker.getBytes(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "Unable to record Fast Connect startup", error);
        }
    }

    @SuppressWarnings("deprecation")
    private synchronized void onProfileState(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        EarbudAdapter adapter = EarbudAdapters.forDevice(device);
        if (adapter == null) return;
        String address = EarbudAdapters.addressKey(device.getAddress());
        DeviceSession deviceSession = sessions.computeIfAbsent(address, key -> new DeviceSession(key, adapter));
        if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
            deviceSession.aclConnected = false;
            clearSurface(deviceSession, device);
            deviceSession.headsetState = BluetoothProfile.STATE_DISCONNECTED;
            deviceSession.mediaState = BluetoothProfile.STATE_DISCONNECTED;
            announceAudioDisconnection(deviceSession, device);
            deviceSession.resetReconnect();
            trace(deviceSession, "ACL disconnected");
            return;
        }
        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            deviceSession.aclConnected = true;
            openWindow(deviceSession, "ACL connected");
            requestBatteryProbe(deviceSession, device);
            requestNativeScan(deviceSession, device);
            return;
        }
        boolean headset = BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED.equals(action);
        if (!headset && !BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(action)) return;
        int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
        if (state < BluetoothProfile.STATE_DISCONNECTED || state > BluetoothProfile.STATE_DISCONNECTING) return;
        if (headset) deviceSession.headsetState = state;
        else deviceSession.mediaState = state;
        if (!deviceSession.aclConnected && deviceSession.headsetState == BluetoothProfile.STATE_DISCONNECTED
                && deviceSession.mediaState == BluetoothProfile.STATE_DISCONNECTED) {
            clearSurface(deviceSession, device);
            announceAudioDisconnection(deviceSession, device);
            deviceSession.resetReconnect();
        } else if (state == BluetoothProfile.STATE_CONNECTING || state == BluetoothProfile.STATE_CONNECTED) {
            openWindow(deviceSession, headset ? "HFP" : "A2DP");
        }
        trace(deviceSession, (headset ? "HFP" : "A2DP") + " state=" + state);
        if (state == BluetoothProfile.STATE_CONNECTED) {
            revisitSmartScene(deviceSession);
            if (deviceSession.confirmAudioConnection()) {
                if (!deviceSession.presentation.allowsIsland()) {
                    trace(deviceSession, "Connection Island skipped: presentation=" + deviceSession.presentation);
                } else if (postConnectionIsland(deviceSession, device, true)) {
                    deviceSession.connectionIslandAt = SystemClock.elapsedRealtime();
                    deviceSession.islandDispatched = true;
                }
            }
            requestBatteryProbe(deviceSession, device);
            requestNativeScan(deviceSession, device);
            showMeasuredBattery(deviceSession, device);
            if (deviceSession.surfaceBattery != null && !deviceSession.surfaceConnected) {
                publishSurfaceBattery(deviceSession, device, deviceSession.surfaceBattery);
            }
        }
    }

    private void announceAudioDisconnection(DeviceSession session, BluetoothDevice device) {
        if (session.confirmAudioDisconnection() && presentation.resolve(false).allowsIsland()) {
            postConnectionIsland(session, device, false);
        }
    }

    private boolean postConnectionIsland(DeviceSession session, BluetoothDevice device, boolean connected) {
        Application app = bluetoothApp;
        if (app == null || !NativeBatteryPopup.isUnlocked(app)) {
            trace(session, "Connection Island skipped: screen off, locked or Bluetooth host unavailable");
            return false;
        }
        boolean posted = ConnectionIsland.post(app, device, session.adapter, connected);
        trace(session, "Connection Island " + (connected ? "connected" : "disconnected") + " posted=" + posted);
        return posted;
    }

    private void requestBatteryProbe(DeviceSession deviceSession, BluetoothDevice device) {
        if (deviceSession.batteryProbePending || deviceSession.reconnectBattery != null || !canShow(deviceSession)
                || deviceSession.batteryAttempts >= MAX_BATTERY_ATTEMPTS
                || (deviceSession.batteryAttempts > 0 && !hasConnectedProfile(deviceSession))) return;
        Application app = bluetoothApp;
        if (app == null) return;
        deviceSession.batteryProbePending = true;
        long window = deviceSession.reconnectAt;
        int attempt = ++deviceSession.batteryAttempts;
        long delay = attempt == 1 ? 0 : attempt == 2 ? 250 : 650;
        trace(deviceSession, "Direct Buds battery read queued (" + attempt + "/" + MAX_BATTERY_ATTEMPTS
                + ", delay=" + delay + " ms)");
        new Handler(app.getMainLooper()).postDelayed(
                () -> deviceSession.batteryWorker.execute(() -> readBattery(deviceSession, device, window, attempt)), delay);
    }

    private void readBattery(DeviceSession deviceSession, BluetoothDevice device, long window, int attempt) {
        synchronized (this) {
            if (window != deviceSession.reconnectAt || !canShow(deviceSession)) return;
        }
        EarbudConnection.BatteryLevels levels = null;
        String result;
        try (EarbudConnection session = deviceSession.adapter.connect(device)) {
            ScheduledFuture<?> timeout = batteryDeadline.schedule(() -> {
                try {
                    session.close();
                } catch (IOException ignored) {
                    // A disconnect may already have closed the socket.
                }
            }, BATTERY_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            try {
                session.open();
                levels = session.readBatteryLevels();
                result = "Direct Buds battery: " + levels;
            } finally {
                timeout.cancel(false);
            }
        } catch (IOException | RuntimeException error) {
            result = "Direct Buds battery read failed: " + error.getMessage();
        }
        final EarbudConnection.BatteryLevels measured = levels;
        final String observation = result;
        Application app = bluetoothApp;
        if (app != null) app.getMainExecutor().execute(
                () -> onBatteryProbeFinished(deviceSession, device, window, attempt, measured, observation));
    }

    private synchronized void onBatteryProbeFinished(DeviceSession deviceSession, BluetoothDevice device, long window, int attempt,
            EarbudConnection.BatteryLevels levels, String observation) {
        if (window != deviceSession.reconnectAt || !canShow(deviceSession)) return;
        deviceSession.batteryProbePending = false;
        trace(deviceSession, observation + " (attempt " + attempt + ") at +"
                + (SystemClock.elapsedRealtime() - window) + " ms");
        if (levels != null && levels.right >= 0) deviceSession.measuredRightPercent = levels.right & 127;
        if (levels != null && levels.hasReadings()) publishSurfaceBattery(deviceSession, device, levels);
        if (levels != null && levels.left >= 0 && levels.right >= 0) {
            EarbudConnection.BatteryLevels displayed = withRetainedCase(bluetoothApp, device, levels);
            if (CaseBattery.percent(displayed.box) >= 0) {
                deviceSession.reconnectBattery = displayed;
                revisitSmartScene(deviceSession);
                showMeasuredBattery(deviceSession, device);
                return;
            }
        }
        if (deviceSession.batteryAttempts < MAX_BATTERY_ATTEMPTS) {
            if (!hasConnectedProfile(deviceSession)) trace(deviceSession, "Battery retry waiting for A2DP/HFP connected");
            requestBatteryProbe(deviceSession, device);
        } else {
            trace(deviceSession, "Battery read attempts exhausted without all three readings");
        }
    }

    static EarbudConnection.BatteryLevels withRetainedCase(Context context, BluetoothDevice device,
            EarbudConnection.BatteryLevels levels) {
        if (context == null || CaseBattery.percent(levels.box) >= 0) return levels;
        Bundle cached = BudsStateProvider.call(context, "readCase", BudsStateProvider.target(device.getAddress()));
        int percent = cached == null ? -1 : cached.getInt("casePercent", -1);
        return percent >= 0 ? new EarbudConnection.BatteryLevels(levels.left, levels.right, percent) : levels;
    }

    private void watchSurfaceOptions(Application app) {
        app.getContentResolver().registerContentObserver(BudsStateProvider.OPTIONS_URI, false,
                new android.database.ContentObserver(new Handler(app.getMainLooper())) {
                    @Override public void onChange(boolean selfChange) { refreshSurfaceOptions(app); }
                });
        refreshSurfaceOptions(app);
    }

    private synchronized void refreshSurfaceOptions(Application app) {
        Bundle options = BudsStateProvider.call(app, "options", null);
        if (options == null) return;
        presentation = ConnectionPresentation.read(options.getString("connectionPresentation"), true);
        boolean enabled = options.getBoolean("focus", true);
        if (enabled == focusEnabled) return;
        focusEnabled = enabled;
        BluetoothManager manager = app.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return;
        for (DeviceSession session : sessions.values()) {
            if (!session.surfaceConnected || session.surfaceBattery == null) continue;
            BluetoothDevice device = adapter.getRemoteDevice(session.address);
            if (enabled) FocusCard.post(app, device, session.surfaceBattery, session.surfaceActions[0]);
            else FocusCard.cancel(app, device);
        }
    }

    private void watchSurfaceActions(Application app) {
        IntentFilter filter = new IntentFilter();
        for (int i = READ_SURFACE_STATUS; i <= 2; i++) filter.addAction(SURFACE_ACTION + i);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE,
                        BluetoothDevice.class);
                DeviceSession deviceSession = findSession(device);
                if (deviceSession == null || !deviceSession.surfaceConnected) return;
                int mode = intent.getIntExtra("mode", Integer.MIN_VALUE);
                long window = intent.getLongExtra("session", -1);
                if (window != deviceSession.reconnectAt) return;
                if (mode == READ_SURFACE_STATUS || (mode >= -1 && mode <= 2)) {
                    updateSurface(deviceSession, device, mode, window);
                }
            }
        }, filter, Context.RECEIVER_NOT_EXPORTED);
    }

    private void publishSurfaceBattery(DeviceSession deviceSession, BluetoothDevice device, EarbudConnection.BatteryLevels levels) {
        deviceSession.recordBattery(levels, SystemClock.elapsedRealtime());
        if (!hasConnectedProfile(deviceSession)) return;
        Application app = bluetoothApp;
        if (app == null) return;
        boolean first = !deviceSession.surfaceConnected;
        if (first) {
            deviceSession.surfaceActions = new PendingIntent[4];
            for (int i = -1; i <= 2; i++) {
                deviceSession.surfaceActions[i + 1] = surfaceAction(app, device, i, deviceSession.reconnectAt);
            }
            deviceSession.surfaceBatteryRequest =
                    surfaceAction(app, device, READ_SURFACE_STATUS, deviceSession.reconnectAt);
            deviceSession.surfaceConnected = true;
        }
        publishMiLinkState(deviceSession, device);
        if (focusEnabled) FocusCard.post(app, device, levels, deviceSession.surfaceActions[0]);
        if (first) updateSurface(deviceSession, device, READ_SURFACE_ANC, deviceSession.reconnectAt);
    }

    private static PendingIntent surfaceAction(Application app, BluetoothDevice device, int command, long window) {
        Intent action = new Intent(SURFACE_ACTION + command).setPackage(PACKAGE)
                .setIdentifier(device.getAddress() + ":" + window)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(BluetoothDevice.EXTRA_DEVICE, device).putExtra("mode", command)
                .putExtra("session", window);
        return PendingIntent.getBroadcast(app, 40 + command, action,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void publishMiLinkState(DeviceSession deviceSession, BluetoothDevice device) {
        if (!deviceSession.surfaceConnected || deviceSession.surfaceBattery == null) return;
        Bundle state = new Bundle();
        state.putParcelable("device", device);
        state.putString("address", deviceSession.address);
        state.putLong("session", deviceSession.reconnectAt);
        EarbudConnection.BatteryLevels battery = deviceSession.surfaceBattery;
        state.putIntArray("battery", new int[] {battery.left, battery.right, battery.box});
        state.putInt("mode", deviceSession.surfaceMode);
        state.putLong("batteryAt", deviceSession.surfaceBatteryAt);
        state.putIntArray("batteryRetained", new int[] {
                deviceSession.retainedLeftPercent, deviceSession.retainedRightPercent, deviceSession.retainedCasePercent
        });
        state.putLong("ancResultAt", deviceSession.surfaceAncResultAt);
        state.putParcelable("batteryRequest", deviceSession.surfaceBatteryRequest);
        state.putParcelableArray("actions", deviceSession.surfaceActions);
        state.putParcelable("settings", FocusCard.settings(bluetoothApp, device));
        BudsStateProvider.call(bluetoothApp, "publish", state);
    }

    private void clearSurface(DeviceSession deviceSession, BluetoothDevice device) {
        boolean posted = deviceSession.surfaceConnected;
        XiaomiAncSession xiaomiAnc = deviceSession.xiaomiAnc;
        if (xiaomiAnc != null) {
            deviceSession.xiaomiAnc = null;
            xiaomiAncWorker.post(xiaomiAnc::close);
        }
        deviceSession.surfaceConnected = false;
        deviceSession.surfaceStatusPending = false;
        deviceSession.surfaceBattery = null;
        deviceSession.surfaceBatteryAt = 0;
        deviceSession.retainedLeftPercent = -1;
        deviceSession.retainedRightPercent = -1;
        deviceSession.retainedCasePercent = -1;
        deviceSession.surfaceMode = -1;
        deviceSession.surfaceAncResultAt = 0;
        if (!posted) return;
        for (PendingIntent action : deviceSession.surfaceActions) action.cancel();
        deviceSession.surfaceActions = null;
        deviceSession.surfaceBatteryRequest.cancel();
        deviceSession.surfaceBatteryRequest = null;
        BudsStateProvider.call(bluetoothApp, "clear", BudsStateProvider.target(deviceSession.address));
        FocusCard.cancel(bluetoothApp, device);
    }

    private synchronized void updateSurface(DeviceSession deviceSession, BluetoothDevice device, int selection, long window) {
        boolean statusRefresh = selection == READ_SURFACE_STATUS;
        if (!deviceSession.surfaceConnected || window != deviceSession.reconnectAt) return;
        boolean useXiaomiAnc = XiaomiAncSession.supports(deviceSession.adapter);
        if (useXiaomiAnc) {
            requestXiaomiAnc(deviceSession, device, selection, window);
            if (!statusRefresh) return;
        }
        if (statusRefresh) {
            if (deviceSession.surfaceStatusPending) return;
            deviceSession.surfaceStatusPending = true;
        }
        long timeoutMs = selection >= -1 ? SURFACE_COMMAND_TIMEOUT_MS : BATTERY_PROBE_TIMEOUT_MS;
        deviceSession.batteryWorker.execute(() -> {
            synchronized (this) {
                if (!deviceSession.surfaceConnected || window != deviceSession.reconnectAt) return;
            }
            try (EarbudConnection session = deviceSession.adapter.connect(device)) {
                ScheduledFuture<?> timeout = batteryDeadline.schedule(() -> {
                    try {
                        session.close();
                    } catch (IOException ignored) {
                        // The session may already be closed.
                    }
                }, timeoutMs, TimeUnit.MILLISECONDS);
                int mode = -1;
                EarbudConnection.BatteryLevels battery = null;
                try {
                    session.open();
                    if (selection == READ_SURFACE_STATUS) {
                        if (!useXiaomiAnc) {
                            try {
                                mode = session.readNoiseMode();
                            } catch (IOException error) {
                                trace(deviceSession, "Surface ANC refresh failed: " + error.getMessage());
                            }
                        }
                        try {
                            battery = session.readBatteryLevels();
                        } catch (IOException error) {
                            Log.d(FocusCard.TAG, "Không lấy được trạng thái pin khi làm mới", error);
                        }
                    } else if (selection == READ_SURFACE_ANC) {
                        mode = session.readNoiseMode();
                    } else {
                        mode = selection == -1 ? (session.readNoiseMode() + 1) % 3 : selection;
                        session.setNoiseMode(mode);
                    }
                } finally {
                    timeout.cancel(false);
                }
                final int confirmed = mode;
                final EarbudConnection.BatteryLevels measured = battery;
                bluetoothApp.getMainExecutor().execute(() -> {
                    synchronized (FastConnectPopup.this) {
                        if (!deviceSession.surfaceConnected || deviceSession.reconnectAt != window) return;
                        if (measured != null) {
                            deviceSession.recordBattery(measured, SystemClock.elapsedRealtime());
                        }
                        if (confirmed >= 0) {
                            deviceSession.surfaceMode = confirmed;
                            trace(deviceSession, "Surface ANC confirmed: " + confirmed);
                        }
                        if (selection >= 0) recordSurfaceAncResult(deviceSession);
                        publishMiLinkState(deviceSession, device);
                    }
                });
            } catch (IOException | RuntimeException error) {
                Log.w(FocusCard.TAG, "Buds surface request failed: " + selection, error);
                trace(deviceSession, "Surface request " + selection + " failed: " + error.getMessage());
                if (selection >= 0) bluetoothApp.getMainExecutor().execute(() -> {
                    synchronized (FastConnectPopup.this) {
                        if (!deviceSession.surfaceConnected || deviceSession.reconnectAt != window) return;
                        deviceSession.surfaceMode = -1;
                        recordSurfaceAncResult(deviceSession);
                        publishMiLinkState(deviceSession, device);
                    }
                });
            } finally {
                if (statusRefresh) synchronized (this) {
                    if (deviceSession.reconnectAt == window) deviceSession.surfaceStatusPending = false;
                }
            }
        });
    }

    private void requestXiaomiAnc(DeviceSession session, BluetoothDevice device, int selection, long window) {
        if (xiaomiAncWorker == null) {
            HandlerThread thread = new HandlerThread("EarBudsGlobal Xiaomi ANC");
            thread.start();
            xiaomiAncWorker = new Handler(thread.getLooper());
        }
        if (session.xiaomiAnc == null) {
            session.xiaomiAnc = new XiaomiAncSession(bluetoothApp, device, xiaomiAncWorker,
                    (mode, finished) -> bluetoothApp.getMainExecutor().execute(() -> {
                        synchronized (FastConnectPopup.this) {
                            if (!session.surfaceConnected || window != session.reconnectAt) return;
                            if (mode >= 0) session.surfaceMode = mode;
                            if (finished) recordSurfaceAncResult(session);
                            publishMiLinkState(session, device);
                        }
                    }));
        }
        XiaomiAncSession xiaomiAnc = session.xiaomiAnc;
        boolean headset = session.headsetState == BluetoothProfile.STATE_CONNECTED;
        xiaomiAncWorker.post(() -> xiaomiAnc.request(selection, headset));
    }

    private void recordSurfaceAncResult(DeviceSession deviceSession) {
        deviceSession.surfaceAncResultAt = SystemClock.elapsedRealtime();
    }

    private boolean hasConnectedProfile(DeviceSession deviceSession) {
        return deviceSession.headsetState == BluetoothProfile.STATE_CONNECTED || deviceSession.mediaState == BluetoothProfile.STATE_CONNECTED;
    }

    private void showMeasuredBattery(DeviceSession deviceSession, BluetoothDevice device) {
        if (deviceSession.batteryPopupRequested || !canShowPopup(deviceSession)
                || !hasConnectedProfile(deviceSession)) return;
        if (deviceSession.reconnectBattery == null) {
            trace(deviceSession, "Popup route waiting for valid earbud and case battery");
            return;
        }
        Application app = bluetoothApp;
        if (app == null || !NativeBatteryPopup.isUnlocked(app)) return;
        deviceSession.batteryPopupRequested = true;
        try {
            NativeBatteryPopup.launch(app, device, deviceSession.reconnectBattery);
        } catch (IOException | RuntimeException error) {
            trace(deviceSession, "Native popup request failed: " + error);
        }
    }

    private void openWindow(DeviceSession deviceSession, String event) {
        if (!deviceSession.beginReconnect(SystemClock.elapsedRealtime())) return;
        deviceSession.smartPresentation = presentation == ConnectionPresentation.SMART;
        deviceSession.presentation = resolvePresentation(deviceSession);
        trace(deviceSession, "Reconnect window opened for " + deviceSession.adapter.modelId() + " by " + event
                + " (presentation=" + deviceSession.presentation + ")");
    }

    private synchronized boolean canShowPopup(DeviceSession deviceSession) {
        return deviceSession != null && deviceSession.presentation.allowsPopup() && canShow(deviceSession);
    }

    private synchronized boolean blockStockPopup(DeviceSession deviceSession) {
        return deviceSession.reconnectAt >= 0 && !deviceSession.presentation.allowsPopup()
                && SystemClock.elapsedRealtime() - deviceSession.reconnectAt < RECONNECT_WINDOW_MS;
    }

    private void revisitSmartScene(DeviceSession session) {
        if (!canShow(session) || !session.smartPresentation || session.islandDispatched
                || session.presentation != ConnectionPresentation.ISLAND) return;
        session.presentation = ConnectionPresentation.SMART.resolve(detectSmartScene(session).isHome());
    }

    private ConnectionPresentation resolvePresentation(DeviceSession session) {
        ConnectionPresentation mode = presentation;
        if (mode != ConnectionPresentation.SMART) return mode;
        return mode.resolve(detectSmartScene(session).isHome());
    }

    private SmartConnectionScene.Scene detectSmartScene(DeviceSession session) {
        Application app = bluetoothApp;
        Class<?> service = hookedService;
        if (app == null) return SmartConnectionScene.Scene.OTHER_OR_UNKNOWN;
        ClassLoader loader = service == null ? app.getClassLoader() : service.getClassLoader();
        SmartConnectionScene.Scene result = scene.detect(app, loader);
        if (session != null) trace(session, "Smart connection scene: " + result);
        return result;
    }

    private boolean isReconnectWindow(DeviceSession session) {
        return session != null && session.reconnectAt >= 0
                && SystemClock.elapsedRealtime() - session.reconnectAt < RECONNECT_WINDOW_MS;
    }

    private synchronized boolean canShow(DeviceSession deviceSession) {
        return isReconnectWindow(deviceSession) && !deviceSession.popupStarted;
    }

    private synchronized void markPopupStarted(DeviceSession deviceSession) {
        if (!canShow(deviceSession)) return;
        deviceSession.popupStarted = true;
        trace(deviceSession, "Xiaomi Fast Connect reported popup started for " + deviceSession.adapter.modelId());
    }

    private synchronized void trace(DeviceSession deviceSession, String message) {
        if (deviceSession != null && !deviceSession.cycleTrace.add(message)) return;
        Log.i(TAG, message);
        if (bluetoothApp != null) recordStage(bluetoothApp, message);
    }

    private static boolean isDeviceExcluded(String[] exclusions, EarbudAdapter adapter) {
        if (exclusions == null) return false;
        for (String id : exclusions) {
            if (id != null && (id.contains(adapter.modelId()) || adapter.matchesModel(id))) return true;
        }
        return false;
    }

    static boolean matchesDevice(BluetoothDevice device) {
        return EarbudAdapters.forDevice(device) != null;
    }

    static boolean matchesAddress(String address) {
        return EarbudAdapters.forAddress(address) != null;
    }

    private static boolean matchesPacket(Method getDeviceId, Object service, byte[] packet,
            int version, EarbudAdapter adapter) {
        try {
            return packet != null && packet.length > V1_STATE_BYTE
                    && adapter.matchesModel(getDeviceId.invoke(service, version, packet));
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "Could not identify native advertisement", error);
            return false;
        }
    }
}
