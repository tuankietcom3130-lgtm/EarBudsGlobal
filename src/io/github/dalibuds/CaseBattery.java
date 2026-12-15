// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

/** The cache keeps a percentage only, so an old charging bit can never be reused. */
final class CaseBattery {
    static int percent(int raw) {
        return raw >= 0 && raw <= 255 && (raw & 127) <= 100 ? raw & 127 : -1;
    }

    static int forDisplay(int measured, int cached, boolean retain) {
        int live = percent(measured);
        if (live >= 0) return live;
        return retain && cached >= 0 && cached <= 100 ? cached : -1;
    }
}
