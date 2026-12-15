#!/usr/bin/env python3
"""Materialize the pinned HyperEars source with EarBudsGlobal's local integration changes."""
import shutil
import sys
from pathlib import Path

source, output, component = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3]
if output.exists():
    shutil.rmtree(output)
shutil.copytree(source, output)


def replace(path, old, new):
    file = output / ("dev/hyperears/" + path)
    text = file.read_text()
    if text.count(old) != 1:
        raise RuntimeError(f"Upstream anchor changed: {path}")
    file.write_text(text.replace(old, new))


if component == "integration":
    model = "integration/EarbudAdapter.kt"
    replace(model, "    val serviceUuids: Set<String> = emptySet(),",
            "    val serviceUuids: Set<String> = emptySet(),\n    val earBudsGlobalBuds8Lite: Boolean = false,")
    replace(model, "    private val vivoGroup =", '''    private val redmiGroup = GroupMetadata("redmi", "REDMI")
    private val vivoGroup =''')
    replace(model, "        add(Registration(vivoGroup, ::VivoTwsAir3ProAdapter))", '''        add(Registration(redmiGroup, ::RedmiBuds8LiteAdapter))
        add(Registration(vivoGroup, ::VivoTwsAir3ProAdapter))''')
    anchor = "        if (PlatformReservedHeadsetPolicy.reserves(identity)) return null"
    replace(model, anchor, '''        if (identity.earBudsGlobalBuds8Lite) {
            return RedmiBuds8LiteAdapter().takeUnless { it.id in disabledAdapterIds }
        }
''' + anchor)
    replace(model, "        if (forcedAdapterId == null) {",
            "        if (identity.earBudsGlobalBuds8Lite) return null\n        if (forcedAdapterId == null) {")
    (output / "dev/hyperears/integration/RedmiBuds8LiteAdapter.kt").write_text('''// SPDX-License-Identifier: GPL-3.0-only
package dev.hyperears.integration

/** The verified BudsLink channel is owned by the existing EarBudsGlobal driver. */
class RedmiBuds8LiteAdapter : EarbudAdapter() {
    override val id = "01013A01"
    override val displayName = "REDMI Buds 8 Lite"
    override val resolution = AdapterResolution.EXACT_MATCH
    override val integrationEnabled = false

    override fun matches(identity: EarbudIdentity) = identity.earBudsGlobalBuds8Lite
}
''')
elif component == "runtime":
    (output / "dev/hyperears/MainActivity.kt").unlink()
    replace("bridge/HeadsetSettingsNavigator.kt", '"dev.hyperears.MainActivity"',
            '"io.github.dalibuds.MainActivity"')
    replace("bridge/ModuleContract.kt", 'const val MODULE_PACKAGE = "dev.hyperears"',
            'const val MODULE_PACKAGE = "io.github.dalibuds.reconnect"')
    replace("hook/HookEntry.kt", "import dev.hyperears.integration.ControlAppCatalog\n", "")
    replace("hook/HookEntry.kt", '''            else -> ControlAppCatalog.find(param.packageName)
                ?.let { listOf(ControlAppProcessHook(it)) }
                .orEmpty()''', "            else -> emptyList()")
    replace("hook/HookEntry.kt", "        if (!param.isFirstPackage) return",
            '''        if (android.os.Build.VERSION.SDK_INT < 35 || !param.isFirstPackage) return''')
    replace("hook/BluetoothProcessHook.kt", "        val identity = device.toEarbudIdentity()", '''
        val context = bluetoothContext ?: return
        val identity = device.toEarbudIdentity().copy(
            earBudsGlobalBuds8Lite = isEarBudsGlobalDevice(context, device),
        )'''.lstrip("\n"))
    replace("hook/BluetoothProcessHook.kt", "    override fun install() {", '''    @Volatile private var bluetoothContext: Context? = null

    @SuppressLint("MissingPermission")
    private fun isEarBudsGlobalDevice(context: Context, device: BluetoothDevice): Boolean {
        val uri = android.net.Uri.parse("content://io.github.dalibuds.reconnect.state")
        return runCatching {
            context.contentResolver.call(uri, "registrations", null, null)
                ?.getStringArrayList("addresses")?.any { it.equals(device.address, ignoreCase = true) } == true
        }.getOrDefault(false)
    }

    override fun install() {''')
    replace("hook/BluetoothProcessHook.kt",
            "                EarbudSessionService.onCreate(instance as? Context)", '''                bluetoothContext = instance as? Context
                EarbudSessionService.onCreate(bluetoothContext)
                bluetoothContext?.let {
                    runCatching {
                        it.contentResolver.call(
                            android.net.Uri.parse("content://io.github.dalibuds.reconnect.state"),
                            "ready", null, null,
                        )
                    }
                }''')
    replace("hook/BluetoothProcessHook.kt", "                EarbudSessionService.onDestroy()",
            "                bluetoothContext = null\n                EarbudSessionService.onDestroy()")
else:
    raise ValueError(component)
