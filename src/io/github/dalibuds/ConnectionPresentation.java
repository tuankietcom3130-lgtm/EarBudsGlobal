// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

public enum ConnectionPresentation {
    SMART, POPUP, ISLAND, BOTH, OFF;

    static boolean isValid(String name) {
        for (ConnectionPresentation mode : values()) {
            if (mode.name().equals(name)) return true;
        }
        return false;
    }

    static ConnectionPresentation read(String name, boolean previouslyShowedPopup) {
        return isValid(name) ? valueOf(name) : previouslyShowedPopup ? BOTH : ISLAND;
    }

    ConnectionPresentation resolve(boolean homeInForeground) {
        return this == SMART ? (homeInForeground ? POPUP : ISLAND) : this;
    }

    boolean allowsPopup() {
        return this == POPUP || this == BOTH;
    }

    boolean allowsIsland() {
        return this == ISLAND || this == BOTH;
    }
}
