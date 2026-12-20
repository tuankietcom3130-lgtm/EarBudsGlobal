// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

/** The Xiaomi Settings 1.85 headset service contract on Dali. Owned by the ANC worker. */
final class XiaomiAncSession implements ServiceConnection {
    private static final String TAG = "DaliBudsAnc";
    private static final String ACTION = "miui.bluetooth.mible.BluetoothHeadsetService";
    private static final String SERVICE = "com.android.bluetooth.ble.app.IMiuiHeadsetService";
    private static final String CALLBACK = "com.android.bluetooth.ble.app.IMiuiHeadsetCallback";
    private static final int REGISTER = 2;
    private static final int UNREGISTER = 3;
    private static final int CHANGE_MODE = 9;
    private static final int GET_CONFIG = 12;
    private static final int GET_COMMON = 14;
    private static final int GET_CACHED_INFO = 109;
    private static final int GET_MMA_STATE = 123;
    private static final int NO_COMMAND = -2;
    private static final int CYCLE = -1;
    private static final long TIMEOUT_MS = 4000;

    interface Listener {
        void onMode(int mode, boolean commandFinished);
    }

    static boolean supports(EarbudAdapter adapter) {
        return adapter == EarbudAdapters.REDMI_BUDS_8_LITE
                && "dali".equals(Build.DEVICE)
                && "OS4.0.3.0.XONCNXM".equals(Build.VERSION.INCREMENTAL);
    }

    private final Context app;
    private final BluetoothDevice device;
    private final Handler worker;
    private final Listener listener;
    private final Binder callback;
    private final Runnable timeout = this::commandTimedOut;
    private final Runnable readAfterWrite = this::readPendingMode;
    private IBinder service;
    private boolean bound;
    private boolean closed;
    private int currentMode = -1;
    private int requestedMode = NO_COMMAND;
    private int sentMode = -1;
    private boolean headsetConnected;
    private boolean bothCharging;

    XiaomiAncSession(Context app, BluetoothDevice device, Handler worker, Listener listener) {
        this.app = app;
        this.device = device;
        this.worker = worker;
        this.listener = listener;
        callback = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
                if (Binder.getCallingUid() != Process.myUid()) return false;
                data.enforceInterface(CALLBACK);
                String key = data.readString();
                String value = data.readString();
                worker.post(() -> onStatus(key, value));
                return true;
            }
        };
        callback.attachInterface(null, CALLBACK);
    }

    void request(int selection, boolean headset) {
        if (closed) return;
        headsetConnected = headset;
        if (selection >= CYCLE) {
            if (requestedMode != NO_COMMAND) return;
            requestedMode = selection;
            worker.postDelayed(timeout, TIMEOUT_MS);
        }
        try {
            if (service != null) {
                refresh();
            } else if (!bound) {
                Intent intent = new Intent(ACTION).setPackage(FastConnectPopup.PACKAGE);
                bound = app.bindService(intent, Context.BIND_AUTO_CREATE, worker::post, this);
                if (!bound) throw new IllegalStateException("Xiaomi headset service unavailable");
            }
        } catch (RemoteException | RuntimeException error) {
            failed(error);
        }
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        if (closed) return;
        try {
            if (!SERVICE.equals(binder.getInterfaceDescriptor())) {
                throw new IllegalStateException("Unexpected Xiaomi headset service");
            }
            service = binder;
            transmit(REGISTER, callback, null, NO_COMMAND, null);
            refresh();
        } catch (RemoteException | RuntimeException error) {
            failed(error);
        }
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        service = null;
        commandTimedOut();
    }

    @Override public void onBindingDied(ComponentName name) {
        onNullBinding(name);
    }

    @Override public void onNullBinding(ComponentName name) {
        service = null;
        unbind();
        commandTimedOut();
    }

    private void refresh() throws RemoteException {
        // Settings uses the cache for its initial display, then reads the device configuration.
        if (currentMode < 0) readInitialState(transmit(GET_COMMON, null, device, GET_CACHED_INFO, ""));
        sendRequestedMode();
        transmit(GET_CONFIG, null, device, NO_COMMAND, null);
    }

    private void sendRequestedMode() throws RemoteException {
        if (requestedMode == NO_COMMAND || sentMode >= 0 || currentMode < 0) return;
        int target = requestedMode == CYCLE ? (currentMode + 1) % 3 : requestedMode;
        if (bothCharging) {
            Log.d(TAG, "Xiaomi ANC requires taking one earbud out of the case");
            finish(currentMode);
            return;
        }
        if (!headsetConnected) {
            String mma = transmit(GET_COMMON, null, device, GET_MMA_STATE, "0");
            if (!"2".equals(mma) && !"4".equals(mma)) return;
        }
        sentMode = target;
        transmit(CHANGE_MODE, null, device, target, null);
        worker.postDelayed(readAfterWrite, 1500);
        Log.d(TAG, "Xiaomi ANC command submitted: " + target);
    }

    private void onStatus(String key, String value) {
        if (closed || service == null || key == null || value == null) return;
        if (key.equalsIgnoreCase(device.getAddress())) {
            String[] fields = value.split(",", -1);
            if (fields.length == 16) {
                updateCharging(fields);
                accept(parseReportedMode(fields[7]), true);
            }
        } else if (key.equalsIgnoreCase("FIRST_INFOS" + device.getAddress())) {
            readInitialState(value);
        }
        if (requestedMode == NO_COMMAND || sentMode >= 0) return;
        try {
            sendRequestedMode();
        } catch (RemoteException | RuntimeException error) {
            failed(error);
        }
    }

    private void readInitialState(String value) {
        if (value == null || currentMode >= 0) return;
        String[] fields = value.split("\\|", -1);
        if (fields.length != 4) return;
        updateCharging(fields[2].split(",", -1));
        if (fields[0].matches("[012]")) accept(fields[0].charAt(0) - '0', false);
    }

    static int parseReportedMode(String value) {
        return value != null && value.matches("0[012](?:[0-9a-fA-F]{2})?")
                ? value.charAt(1) - '0' : -1;
    }

    private void updateCharging(String[] fields) {
        if (fields.length < 2 || fields[0].isEmpty() || fields[1].isEmpty()) return;
        try {
            int left = Integer.parseInt(fields[0]);
            int right = Integer.parseInt(fields[1]);
            bothCharging = left >= 128 && left < 255 && right >= 128 && right < 255;
        } catch (NumberFormatException ignored) {
            // Ignore a report without Xiaomi battery levels.
        }
    }

    private void readPendingMode() {
        if (service == null || sentMode < 0) return;
        try {
            transmit(GET_CONFIG, null, device, NO_COMMAND, null);
        } catch (RemoteException | RuntimeException error) {
            failed(error);
        }
    }

    private void accept(int mode, boolean deviceReport) {
        if (mode < 0 || (!deviceReport && currentMode >= 0)) return;
        if (deviceReport && sentMode >= 0 && sentMode == mode) {
            currentMode = mode;
            finish(mode);
        } else if (mode != currentMode) {
            currentMode = mode;
            listener.onMode(mode, false);
        }
    }

    private void commandTimedOut() {
        if (requestedMode == NO_COMMAND) return;
        Log.d(TAG, "Xiaomi ANC command did not receive a matching device report");
        finish(currentMode);
    }

    private void finish(int mode) {
        requestedMode = NO_COMMAND;
        sentMode = -1;
        worker.removeCallbacks(timeout);
        worker.removeCallbacks(readAfterWrite);
        listener.onMode(mode, true);
    }

    private void failed(Exception error) {
        Log.w(TAG, "Xiaomi ANC service request failed", error);
        commandTimedOut();
        unbind();
    }

    void close() {
        closed = true;
        worker.removeCallbacks(timeout);
        worker.removeCallbacks(readAfterWrite);
        unbind();
    }

    private void unbind() {
        if (service != null) {
            try {
                transmit(UNREGISTER, callback, device, NO_COMMAND, null);
            } catch (RemoteException | RuntimeException error) {
                Log.d(TAG, "Xiaomi ANC callback cleanup failed", error);
            }
        }
        service = null;
        currentMode = -1;
        bothCharging = false;
        if (bound) {
            app.unbindService(this);
            bound = false;
        }
    }

    private String transmit(int transaction, IBinder listenerBinder, BluetoothDevice target,
            int command, String argument) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            if (listenerBinder != null) data.writeStrongBinder(listenerBinder);
            if (command != NO_COMMAND) data.writeInt(command);
            if (argument != null) data.writeString(argument);
            if (target != null) data.writeTypedObject(target, 0);
            if (!service.transact(transaction, data, reply, 0)) {
                throw new RemoteException("Unsupported Xiaomi headset transaction " + transaction);
            }
            reply.readException();
            return transaction == GET_COMMON ? reply.readString() : null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
