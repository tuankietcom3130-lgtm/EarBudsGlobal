// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;

public final class Entry extends XposedModule {
    private final FastConnectPopup fastConnect = new FastConnectPopup();
    private boolean miLinkInstalled;

    @Override public void onModuleLoaded(ModuleLoadedParam parameter) {
        String process = parameter.getProcessName();
        if (FastConnectPopup.PACKAGE.equals(process)) fastConnect.watchProcess(this);
        if (BudsStateProvider.SETTINGS.equals(process)) watchSettingsProcess();
        if ((FastConnectPopup.PACKAGE + ":ui").equals(process)) new NativeBatteryPopup().watch(this);
        String message = "0.39 libxposed loaded in " + process;
        Log.i(SettingsRows.TAG, message);
        log(Log.INFO, SettingsRows.TAG, message);
    }

    @Override public void onPackageReady(PackageReadyParam parameter) {
        if (FastConnectPopup.PACKAGE.equals(parameter.getPackageName())) {
            if (FastConnectPopup.PACKAGE.equals(android.app.Application.getProcessName())) {
                fastConnect.tryInstall(this, parameter.getClassLoader());
            }
            return;
        }
        if (BudsStateProvider.MILINK.equals(parameter.getPackageName())
                && !miLinkInstalled) {
            miLinkInstalled = true;
            new MiLinkBuds().install(this, parameter.getClassLoader());
            return;
        }
        if (!"com.android.settings".equals(parameter.getPackageName())) return;
        Log.i(SettingsRows.TAG, "0.39 Settings package ready");
        new SettingsCaseBattery().install(this, parameter.getClassLoader());
        installXiaomiNavigation(parameter.getClassLoader());
        installSegmentedWidget(parameter.getClassLoader());
        for (String name : new String[] {
                "BluetoothDeviceDetailsFragment", "DeviceProfilesSettings"
        }) {
            try {
                Class<?> screen = Class.forName("com.android.settings.bluetooth." + name, false,
                        parameter.getClassLoader());
                install(screen, "onResume");
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(SettingsRows.TAG, "Unable to register " + name, error);
            }
        }
    }

    private void watchSettingsProcess() {
        try {
            Method creation = android.app.Instrumentation.class.getDeclaredMethod(
                    "callApplicationOnCreate", android.app.Application.class);
            hook(creation).intercept(chain -> {
                Object result = chain.proceed();
                android.app.Application app = (android.app.Application) chain.getArg(0);
                if (BudsStateProvider.SETTINGS.equals(app.getPackageName())) {
                    app.registerActivityLifecycleCallbacks(new SettingsArtwork());
                    BudsStateProvider.call(app, "ready", null);
                }
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(SettingsRows.TAG, "Cannot observe Settings startup", error);
        }
    }

    private void installXiaomiNavigation(ClassLoader loader) {
        try {
            Class<?> list = Class.forName("com.android.settings.bluetooth.MiuiBluetoothSettings", false, loader);
            Class<?> preference = Class.forName("com.android.settings.bluetooth.BluetoothDevicePreference", false, loader);
            Class<?> cachedDevice = Class.forName("com.android.settingslib.bluetooth.CachedBluetoothDevice", false, loader);
            Method getCachedDevice = preference.getMethod("getCachedDevice");
            hook(list.getDeclaredMethod("onDevicePreferenceClick", preference)).intercept(chain -> {
                try {
                    if (SettingsRows.openFromList(chain.getThisObject(), getCachedDevice.invoke(chain.getArg(0)))) {
                        return null;
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    Log.w(SettingsRows.TAG, "Cannot redirect Bluetooth row", error);
                }
                return chain.proceed();
            });
            hook(list.getDeclaredMethod("checkStartMiuiHeadset", cachedDevice)).intercept(chain -> {
                try {
                    if (SettingsRows.openFromList(chain.getThisObject(), chain.getArg(0))) return true;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    Log.w(SettingsRows.TAG, "Cannot redirect Bluetooth details", error);
                }
                return chain.proceed();
            });
            Log.i(SettingsRows.TAG, "Hooked Xiaomi Bluetooth device navigation");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(SettingsRows.TAG, "Cannot install Xiaomi Bluetooth navigation", error);
        }
    }

    private void installSegmentedWidget(ClassLoader loader) {
        try {
            Class<?> widget = Class.forName("com.android.settingslib.widget.SegmentedButtonPreference", false, loader);
            Class<?> holder = Class.forName("androidx.preference.PreferenceViewHolder", false, loader);
            hook(widget.getDeclaredMethod("onBindViewHolder", holder)).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    SettingsRows.showSegmentedButtons(chain.getThisObject());
                } catch (ReflectiveOperationException | RuntimeException error) {
                    Log.w(SettingsRows.TAG, "Cannot bind hearing-mode widget", error);
                }
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            Log.w(SettingsRows.TAG, "Cannot prepare hearing-mode widget", error);
        }
    }

    private void install(Class<?> screen, String method, Class<?>... arguments)
            throws ReflectiveOperationException {
        hook(screen.getDeclaredMethod(method, arguments)).intercept(chain -> {
            Object result = chain.proceed();
            try {
                SettingsRows.attach(chain.getThisObject());
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                Log.w(SettingsRows.TAG, "Cannot attach to " + screen.getSimpleName(), error);
            }
            return result;
        });
        Log.i(SettingsRows.TAG, "Hooked " + screen.getSimpleName() + "." + method);
    }
}
