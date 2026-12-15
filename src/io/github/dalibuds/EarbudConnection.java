// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import java.io.Closeable;
import java.io.IOException;

interface EarbudConnection extends Closeable {
    void open() throws IOException;
    BatteryLevels readBatteryLevels() throws IOException;
    int readNoiseMode() throws IOException;
    void setNoiseMode(int mode) throws IOException;
    int readEq() throws IOException;
    void setEq(int preset) throws IOException;
    int[] readCurve() throws IOException;
    void setCurve(int[] curve) throws IOException;

    final class BatteryLevels {
        final int left;
        final int right;
        final int box;

        BatteryLevels(int left, int right, int box) {
            this.left = left;
            this.right = right;
            this.box = box;
        }

        boolean hasReadings() {
            return left >= 0 || right >= 0 || box >= 0;
        }

        private static String describe(int value) {
            if (value < 0) return "unknown";
            return (value & 127) + "%" + ((value & 128) != 0 ? " charging" : "");
        }

        @Override public String toString() {
            return "left=" + describe(left) + ", right=" + describe(right) + ", case=" + describe(box);
        }
    }
}
