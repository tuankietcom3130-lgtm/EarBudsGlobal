// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import java.util.ArrayList;
import java.util.List;

/** Preserves stock readings and replaces only components measured recently. */
final class MiLinkBattery {
    static final long MAX_AGE_MS = 12_000;

    static List<?> merge(List<?> stock, int[] measured, long ageMs) {
        if (ageMs < 0 || ageMs > MAX_AGE_MS || measured == null || measured.length != 3) {
            return stock;
        }
        ArrayList<Object> display = new ArrayList<>(stock);
        while (display.size() < 6) display.add(display.size() < 3 ? -1 : 0);
        int[] order = {2, 0, 1};
        boolean changed = false;
        for (int slot = 0; slot < order.length; slot++) {
            int raw = measured[order[slot]];
            if (raw < 0 || raw > 255 || (raw & 127) > 100) continue;
            display.set(slot, raw & 127);
            display.set(slot + 3, raw >>> 7);
            changed = true;
        }
        return changed ? display : stock;
    }
    // HyperEars retains the last valid case percentage for this connection, without a charge flag.
    static List<?> merge(List<?> stock, int[] measured, long ageMs, int[] retained) {
        List<?> fresh = merge(stock, measured, ageMs);
        if (retained == null || retained.length != 3) return fresh;
        ArrayList<Object> display = new ArrayList<>(fresh);
        while (display.size() < 6) display.add(display.size() < 3 ? -1 : 0);
        int[] order = {2, 0, 1};
        boolean changed = false;
        for (int slot = 0; slot < order.length; slot++) {
            Object value = display.get(slot);
            if (value instanceof Number && ((Number) value).intValue() >= 0
                    && ((Number) value).intValue() <= 100) continue;
            int percent = retained[order[slot]];
            if (percent < 0 || percent > 100) continue;
            display.set(slot, percent);
            display.set(slot + 3, 0);
            changed = true;
        }
        return changed ? display : fresh;
    }
}
