// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/** Supplies the retained case reading only for the native Settings battery rendering pass. */
final class SettingsCaseBattery {
    private static final String[] RENDERERS = {
            "plugin.settings.java.tws.MiuiHeadsetBattery$3",
            "plugin.settings.java.tws.MiuiHeadsetBatteryOptimization$2",
            "com.android.settings.bluetooth.tws.MiuiHeadsetBattery$3"
    };
    private final Set<Class<?>> installed = new HashSet<>();

    void install(XposedModule module, ClassLoader loader) {
        try {
            Class<?> split = Class.forName("com.iqiyi.android.qigsaw.core.splitload.SplitDexClassLoader",
                    false, loader);
            for (String name : new String[] {"loadClassItself", "findClass"}) {
                Method method = split.getDeclaredMethod(name, String.class);
                module.hook(method).intercept(chain -> {
                    Object loaded = chain.proceed();
                    if (loaded instanceof Class<?> && isRenderer((String) chain.getArg(0))) {
                        hookRenderer(module, (Class<?>) loaded);
                    }
                    return loaded;
                });
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(FocusCard.TAG, "Unable to watch Settings battery split", error);
        }
        for (String name : RENDERERS) {
            try {
                hookRenderer(module, Class.forName(name, false, loader));
            } catch (ClassNotFoundException ignored) {
                // The plugin is loaded on demand.
            }
        }
    }

    private static boolean isRenderer(String name) {
        for (String renderer : RENDERERS) if (renderer.equals(name)) return true;
        return false;
    }

    private synchronized void hookRenderer(XposedModule module, Class<?> renderer) {
        if (installed.contains(renderer)) return;
        try {
            Field owner = field(renderer, "this$0");
            Class<?> type = owner.getType();
            Field deviceField = field(type, "mDevice");
            Field contextField = field(type, "mContext");
            Field boxField = field(type, "mBoxBattery");
            module.hook(renderer.getDeclaredMethod("run")).intercept(chain -> {
                Object battery = owner.get(chain.getThisObject());
                int live = boxField.getInt(battery);
                if (valid(live)) return chain.proceed();
                BluetoothDevice device = (BluetoothDevice) deviceField.get(battery);
                Reference<?> ref = (Reference<?>) contextField.get(battery);
                Object context = ref == null ? null : ref.get();
                if (!(context instanceof Context) || !FastConnectPopup.matchesDevice(device)) {
                    return chain.proceed();
                }
                Bundle request = new Bundle();
                request.putString("address", device.getAddress());
                Bundle snapshot = BudsStateProvider.call((Context) context, "readCase", request);
                int percent = snapshot == null ? -1 : snapshot.getInt("casePercent", -1);
                if (percent < 0 || percent > 100) return chain.proceed();
                boxField.setInt(battery, percent);
                try {
                    return chain.proceed();
                } finally {
                    boxField.setInt(battery, live);
                }
            });
            installed.add(renderer);
            Log.i(FocusCard.TAG, "Settings case percentage hook: " + renderer.getName());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(FocusCard.TAG, "Settings case percentage renderer unavailable", error);
        }
    }

    static boolean valid(int raw) {
        return raw >= 0 && raw <= 255 && (raw & 127) <= 100;
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> parent = type; parent != null; parent = parent.getSuperclass()) {
            try {
                Field field = parent.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // The optimized renderer inherits the battery fields.
            }
        }
        throw new NoSuchFieldException(name);
    }
}
