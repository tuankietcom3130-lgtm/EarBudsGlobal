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

/** Prefer the Fast Connect plugin's scene decision, as HyperEars does for HyperOS. */
final class SmartConnectionScene {
    private static final String PREFIX = "com.android.bluetooth.ble.app.fastconnect.";
    private ClassLoader previousLoader;
    private Method checker;

    synchronized boolean isHome(Context context, ClassLoader splitLoader) {
        if (splitLoader != previousLoader || checker == null) {
            previousLoader = splitLoader;
            checker = findChecker(splitLoader);
        }
        if (checker != null) {
            try {
                return Boolean.TRUE.equals(checker.invoke(null, context));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Continue with the task information when a ROM-specific checker is unavailable.
            }
        }
        return homeTask(context);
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
            if (task.configuration.windowConfiguration.getActivityType() == 2) return true; // ACTIVITY_TYPE_HOME
            ComponentName top = task.topActivity;
            if (top == null) return false;
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            if (task.baseIntent != null && task.baseIntent.hasCategory(Intent.CATEGORY_HOME)) return true;
            PackageManager packages = context.getPackageManager();
            for (ResolveInfo info : packages.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)) {
                if (info.activityInfo != null && top.getPackageName().equals(info.activityInfo.packageName)
                        && top.getClassName().equals(info.activityInfo.name)) return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Xiaomi may restrict task visibility. A missing result leaves the island path available.
        }
        return false;
    }
}
