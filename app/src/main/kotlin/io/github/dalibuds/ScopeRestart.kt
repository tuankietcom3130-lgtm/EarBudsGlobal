// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds

import java.io.IOException
import java.util.concurrent.TimeUnit

internal enum class ScopeTarget(val label: String, val packageName: String, val restartCommand: String) {
    Bluetooth("Bluetooth Xiaomi", "com.xiaomi.bluetooth",
        "for pid in $(pidof com.xiaomi.bluetooth com.xiaomi.bluetooth:ui); do kill -TERM \"\$pid\" || exit 1; done"),
    PlatformBluetooth("Bluetooth Android (đa hãng)", "com.android.bluetooth",
        "for pid in $(pidof com.android.bluetooth); do kill -TERM \"\$pid\" || exit 1; done"),
    MiLink("MiLink", "com.milink.service", "am force-stop --user current com.milink.service"),
    Settings("Cài đặt hệ thống", "com.android.settings", "am force-stop --user current com.android.settings"),
}

internal object ScopeRestart {
    fun hasRoot() = run("id -u") == "0"

    fun restart(target: ScopeTarget): Boolean =
        run("test \"$(id -u)\" = 0 && { " + target.restartCommand + "; } && printf 'ok'") == "ok"

    private fun run(command: String): String? {
        val process = try {
            ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        } catch (_: IOException) {
            return null
        }
        return try {
            if (!process.waitFor(25, TimeUnit.SECONDS) || process.exitValue() != 0) null
            else process.inputStream.bufferedReader().use { it.readText().trim() }
        } catch (_: IOException) {
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } finally {
            process.destroyForcibly()
        }
    }
}
