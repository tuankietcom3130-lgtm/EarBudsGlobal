// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.bluetooth.BluetoothDevice;
import java.io.IOException;

// HyperEars: protocol selection and connection lifetime are independent.
interface EarbudAdapter {
    String modelId();
    String displayName();
    boolean matchesModel(Object id);
    boolean matchesAddress(String address);
    EarbudConnection connect(BluetoothDevice device) throws IOException;
}
