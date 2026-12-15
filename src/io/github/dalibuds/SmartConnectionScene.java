// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Resolve Smart mode using the Xiaomi scene checker and Android's home task. */
final class SmartConnectionScene {
    private static final String PREFIX = "com.android.bluetooth.ble.app.fastconnect.";
    private ClassLoader previousLoader;
    private Method checker;
    private static final ComponentName MIUI_HOME =
            new ComponentName("com.miui.home", "com.miui.home.launcher.Launcher");

    enum Scene {
        XIAOMI_HOME, HOME_TASK, OTHER_OR_UNKNOWN;

        boolean isHome() {
            return this != OTHER_OR_UNKNOWN;
        }
    }

    synchronized Scene detect(Context context, ClassLoader splitLoader) {
        if (splitLoader != previousLoader || checker == null) {
            previousLoader = splitLoader;
            checker = findChecker(splitLoader);
        }
        if (checker != null) {
            try {
                if (Boolean.TRUE.equals(checker.invoke(null, context))) return Scene.XIAOMI_HOME;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Continue with the task information when a ROM-specific checker is unavailable.
            }
        }
        // The plugin can return false when its process list does not include the launcher.
        return homeTask(context) ? Scene.HOME_TASK : Scene.OTHER_OR_UNKNOWN;
    }

    private static Method findChecker(ClassLoader loader) {
        if (loader == null) return null;
        String[] types = {"airpods.HomeScreenChecker", "airpods.HomeScreenChecker", "Util"};
        String[] names = {"isOnHomeOrCoverScreen", "isOnHomeScreen", "isInLauncher"};
        for (int i = 0; i < names.length; i++) {
            try {
                Class<?> type = Class.forName(PREFIX + types[i], false, loader);
                Method method = type.getDeclaredMethod(names[i], Context.class);
                if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != boolean.class) continue;
                method.setAccessible(true);
                return method;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Try the next known plugin version.
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static boolean homeTask(Context context) {
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            if (manager == null) return false;
            List<ActivityManager.RunningTaskInfo> tasks = manager.getRunningTasks(1);
            if (tasks.isEmpty()) return false;
            ActivityManager.RunningTaskInfo task = tasks.get(0);
            // Task visibility can be filtered for this UID, leaving home behind a foreground app.
            if (!task.isFocused) return false;
            ComponentName top = task.topActivity;
            ComponentName base = task.baseActivity;
            if (MIUI_HOME.equals(top) || MIUI_HOME.equals(base)) return true;
            if (task.baseIntent != null && task.baseIntent.hasCategory(Intent.CATEGORY_HOME)) return true;
            if (task.configuration.windowConfiguration.getActivityType() == 2) return true; // ACTIVITY_TYPE_HOME
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            PackageManager packages = context.getPackageManager();
            for (ResolveInfo info : packages.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)) {
                if (info.activityInfo == null) continue;
                ComponentName component = new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
                if (component.equals(top) || component.equals(base)) return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Xiaomi may restrict task visibility. A missing result leaves the island path available.
        }
        return false;
    }
}
