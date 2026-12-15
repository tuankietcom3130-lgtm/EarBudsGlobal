// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

/**
 * Java port of the HyperEars TWS carrier and native ANC transport.
 * Upstream: silverpoetry/HyperEars, MiLinkCarrierIdentity, MiLinkServiceHook and MiLinkStateCodec.
 */
final class HyperEarsMiLinkPort {
    static final String TWS_DEVICE_ID = "01010607";
    static final int RAW_ANC_ALL_MODES = 7;
    static final int PROPERTY_CHANGED = 4;
    static final int ANC_CHANGED = 8;
    static final int OPERATION_SUCCESS = 100;
    static final int OPERATION_FAILED = 208;

    static boolean supports(int mode) {
        return mode >= 0 && mode <= 2;
    }

    // Dali MiLink 18 uses ANC / transparency / off = 0 / 1 / 2 at the card boundary.
    static int daliTransportMode(int cardMode) {
        switch (cardMode) {
            case 0: return 1;
            case 1: return 2;
            case 2: return 0;
            default: return -1;
        }
    }

    static int daliCardMode(int transportMode) {
        switch (transportMode) {
            case 1: return 0;
            case 2: return 1;
            case 0: return 2;
            default: return -1;
        }
    }
}
