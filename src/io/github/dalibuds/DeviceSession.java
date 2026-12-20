// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.app.PendingIntent;
import android.bluetooth.BluetoothProfile;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Owned by the Bluetooth process. All mutable state is guarded by FastConnectPopup.
final class DeviceSession {
    final String address;
    final EarbudAdapter adapter;
    final ExecutorService batteryWorker = Executors.newSingleThreadExecutor();
    final Set<String> cycleTrace = new HashSet<>();
    boolean aclConnected;
    int headsetState = BluetoothProfile.STATE_DISCONNECTED;
    int mediaState = BluetoothProfile.STATE_DISCONNECTED;
    long reconnectAt = -1;
    private long lastReconnectAt = -1;
    ConnectionPresentation presentation = ConnectionPresentation.BOTH;
    boolean smartPresentation;
    boolean islandDispatched;
    long connectionIslandAt = -1;
    private boolean audioConnected;
    boolean popupStarted;
    boolean nativeScanRequested;
    boolean serviceStartRequested;
    int batteryAttempts;
    boolean batteryProbePending;
    EarbudConnection.BatteryLevels reconnectBattery;
    int measuredRightPercent = -1;
    boolean batteryPopupRequested;
    int surfaceMode = -1;
    XiaomiAncSession xiaomiAnc;
    boolean surfaceConnected;
    boolean surfaceStatusPending;
    EarbudConnection.BatteryLevels surfaceBattery;
    PendingIntent surfaceBatteryRequest;
    long surfaceBatteryAt;
    int retainedLeftPercent = -1;
    int retainedRightPercent = -1;
    int retainedCasePercent = -1;
    long surfaceAncResultAt;
    PendingIntent[] surfaceActions;

    DeviceSession(String address, EarbudAdapter adapter) {
        this.address = address;
        this.adapter = adapter;
    }

    boolean beginReconnect(long now) {
        if (reconnectAt >= 0) return false;
        // A stale PendingIntent must remain stale even when two events share one clock tick.
        reconnectAt = Math.max(now, lastReconnectAt + 1);
        lastReconnectAt = reconnectAt;
        return true;
    }

    boolean confirmAudioConnection() {
        if (audioConnected) return false;
        audioConnected = true;
        return true;
    }

    boolean confirmAudioDisconnection() {
        if (!audioConnected) return false;
        audioConnected = false;
        return true;
    }

    void resetReconnect() {
        if (reconnectAt < 0) return;
        reconnectAt = -1;
        smartPresentation = false;
        islandDispatched = false;
        connectionIslandAt = -1;
        popupStarted = false;
        nativeScanRequested = false;
        serviceStartRequested = false;
        batteryAttempts = 0;
        batteryProbePending = false;
        batteryPopupRequested = false;
        reconnectBattery = null;
        measuredRightPercent = -1;
        cycleTrace.clear();
    }

    void recordBattery(EarbudConnection.BatteryLevels measured, long now) {
        surfaceBattery = measured;
        surfaceBatteryAt = now;
        if (measured.left >= 0) retainedLeftPercent = measured.left & 127;
        if (measured.right >= 0) retainedRightPercent = measured.right & 127;
        if (measured.box >= 0) retainedCasePercent = measured.box & 127;
    }
}
