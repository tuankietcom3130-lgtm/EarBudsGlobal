// SPDX-License-Identifier: GPL-3.0-only
package dev.hyperears.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.hyperears.HyperEarsApplication
import dev.hyperears.integration.ControlOwnership
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.StandardControlRequest
import dev.hyperears.settings.ModuleSettings
import dev.hyperears.settings.ModuleSettingsStore
import dev.hyperears.settings.MoreSettingsTarget
import dev.hyperears.ui.dashboard.DeviceSessionCollection
import dev.hyperears.ui.dashboard.DeviceSessionReducer
import dev.hyperears.ui.dashboard.DeviceSessionSnapshot

/** Lifecycle-bound client for the existing HyperEars session and settings contracts. */
class EarBudsDashboardBridge(
    private val app: HyperEarsApplication,
    private val onDevices: (List<DeviceSessionSnapshot>) -> Unit,
    private val onSettings: (ModuleSettings) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var preferences: SharedPreferences? = null
    private var active = false
    private var sessions = DeviceSessionCollection()

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        main.post { if (active && prefs === preferences) onSettings(ModuleSettingsStore.read(prefs)) }
    }
    private val serviceListener = object : HyperEarsApplication.PreferencesListener {
        override fun onPreferencesChanged(preferences: SharedPreferences?) {
            main.post {
                if (!active) return@post
                this@EarBudsDashboardBridge.preferences?.unregisterOnSharedPreferenceChangeListener(settingsListener)
                this@EarBudsDashboardBridge.preferences = preferences
                preferences?.registerOnSharedPreferenceChangeListener(settingsListener)
                onSettings(preferences?.let { ModuleSettingsStore.synchronizeRemote(app, it) } ?: ModuleSettingsStore.readLocal(app))
            }
        }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!active || intent.action != ModuleContract.ACTION_STATE_CHANGED ||
                !BroadcastIdentity.accepts(context, sentFromPackage, sentFromUid, ModuleContract.BLUETOOTH_PACKAGE)) return
            with(ModuleContract) {
                val state = intent.readState() ?: return
                val token = intent.readSessionToken() ?: return
                sessions = DeviceSessionReducer.reduce(sessions, state, token)
                onDevices(sessions.sessions.values.sortedBy { it.state.deviceName.orEmpty() })
            }
        }
    }

    fun start() {
        if (Build.VERSION.SDK_INT < 35 || active) return
        active = true
        app.registerReceiver(receiver, IntentFilter(ModuleContract.ACTION_STATE_CHANGED), Context.RECEIVER_EXPORTED)
        app.addPreferencesListener(serviceListener)
        refresh()
    }

    fun stop() {
        if (!active) return
        active = false
        app.unregisterReceiver(receiver)
        app.removePreferencesListener(serviceListener)
        preferences?.unregisterOnSharedPreferenceChangeListener(settingsListener)
        preferences = null
        sessions = DeviceSessionCollection()
        onDevices(emptyList())
    }

    fun refresh() {
        if (!active) return
        app.sendBroadcast(ModuleContract.requestState(app.packageName).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
        sessions.sessions.values.forEach { refresh(it) }
    }

    fun refresh(session: DeviceSessionSnapshot) {
        val current = currentSession(session) ?: return
        send(current, StandardControlRequest.Refresh)
    }

    fun setNoiseMode(session: DeviceSessionSnapshot, mode: NoiseMode) {
        val current = currentSession(session) ?: return
        val adapter = current.state.adapter ?: return
        if (current.state.lifecycle.controlOwnership != ControlOwnership.MODULE ||
            !adapter.capabilities.noiseControl || mode !in adapter.supportedNoiseModes) return
        send(current, StandardControlRequest.SetNoiseMode(mode))
    }

    fun openSettings(session: DeviceSessionSnapshot): Boolean {
        val current = currentSession(session) ?: return false
        val address = current.state.address ?: return false
        return HeadsetSettingsNavigator(app).open(address, current.state, MoreSettingsTarget.SYSTEM_SETTINGS)
    }

    fun updateSettings(transform: (ModuleSettings) -> ModuleSettings): Boolean {
        val remote = preferences
        val current = remote?.let(ModuleSettingsStore::read) ?: ModuleSettingsStore.readLocal(app)
        val updated = transform(current)
        if (updated == current) return true
        if (remote != null && !ModuleSettingsStore.write(remote, updated)) return false
        if (!ModuleSettingsStore.writeLocal(app, updated, pendingRemoteWrite = remote == null)) return false
        onSettings(updated)
        return true
    }

    private fun currentSession(session: DeviceSessionSnapshot): DeviceSessionSnapshot? =
        sessions.sessions.values.firstOrNull {
            it.state.address == session.state.address && it.sessionToken == session.sessionToken && it.state.connected
        }

    private fun send(session: DeviceSessionSnapshot, control: StandardControlRequest) {
        val address = session.state.address ?: return
        app.sendBroadcast(ModuleContract.control(control, address, session.sessionToken)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
    }
}
