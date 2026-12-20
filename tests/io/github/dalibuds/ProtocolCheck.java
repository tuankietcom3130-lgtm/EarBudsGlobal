package io.github.dalibuds;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

public final class ProtocolCheck {
    public static void main(String[] args) throws Exception {
        HexFormat hex = HexFormat.of();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            String[] pair = line.split(" ");
            expect(pair[1], Challenge.response(hex.parseHex(pair[0])));
        }
        expect("fedcbac4f200060904000b0100ef",
                BudsSession.frame(0xc4, 0xf2, 9, new byte[]{4, 0, 0x0b, 1, 0}));
        expect("fedcba04510003000901ef",
                BudsSession.frame(0x04, 0x51, 9, new byte[]{1}));
        expectBattery(hex.parseHex("0203010407c950ff"), 201, 80, -1);
        expectBattery(hex.parseHex("04070064e4"), 0, 100, 228);
        expectBattery(hex.parseHex("040765ffff"), -1, -1, -1);
        expectBattery(hex.parseHex("040764"), -1, -1, -1);
        verifyMiLinkCharging();
        verifyRuntimeAncDecoding();
        verifyXiaomiAncReports();
        verifyMiLinkAncMapping();
        verifyDeviceSessions();
        verifyConnectionPresentation();
        verifyCaseBatteryRetention();
        System.out.println("Protocol vectors, battery decoding, MiLink ANC and charging, device session isolation, and connection presentation passed.");
    }

    private static void verifyCaseBatteryRetention() {
        if (CaseBattery.percent(95 | 128) != 95 || CaseBattery.percent(255) != -1
                || CaseBattery.forDisplay(0, 95, true) != 0
                || CaseBattery.forDisplay(-1, 95, true) != 95
                || CaseBattery.forDisplay(-1, 95, false) != -1
                || CaseBattery.forDisplay(-1, -1, true) != -1) {
            throw new AssertionError("Cached case battery must preserve only a valid last reading");
        }
    }

    private static void verifyConnectionPresentation() {
        if (ConnectionPresentation.read(null, true) != ConnectionPresentation.BOTH
                || ConnectionPresentation.read(null, false) != ConnectionPresentation.ISLAND
                || ConnectionPresentation.read("unknown", true) != ConnectionPresentation.BOTH
                || ConnectionPresentation.read("OFF", true).allowsPopup()
                || ConnectionPresentation.OFF.allowsIsland()
                || ConnectionPresentation.SMART.resolve(true) != ConnectionPresentation.POPUP
                || ConnectionPresentation.SMART.resolve(false) != ConnectionPresentation.ISLAND) {
            throw new AssertionError("Connection presentation or legacy preference migration changed");
        }
    }

    private static void verifyDeviceSessions() {
        EarbudAdapter adapter = EarbudAdapters.REDMI_BUDS_8_LITE;
        if (!adapter.matchesModel("01013A01") || !adapter.matchesModel("020101005A")
                || !"02:00:00:00:00:01".equals(EarbudAdapters.addressKey("02:00:00:00:00:01"))) {
            throw new AssertionError("Model registration or address normalization changed");
        }
        DeviceSession first = new DeviceSession("02:00:00:00:00:01", adapter);
        DeviceSession second = new DeviceSession("02:00:00:00:00:02", adapter);
        first.beginReconnect(100);
        second.beginReconnect(100);
        if (!first.confirmAudioConnection() || first.confirmAudioConnection()
                || second.confirmAudioDisconnection() || !first.confirmAudioDisconnection()
                || first.confirmAudioDisconnection() || !first.confirmAudioConnection()) {
            throw new AssertionError("Only real per-device audio transitions should trigger Island hints");
        }
        first.recordBattery(new EarbudConnection.BatteryLevels(228, 218, 95), 101);
        first.surfaceMode = 1;
        second.recordBattery(new EarbudConnection.BatteryLevels(67, 68, 73), 101);
        first.recordBattery(new EarbudConnection.BatteryLevels(100, 90, -1), 102);
        if (first.retainedCasePercent != 95 || second.retainedCasePercent != 73
                || second.surfaceMode != -1 || first.surfaceBattery.left != 100) {
            throw new AssertionError("Battery, case retention or ANC leaked across sessions");
        }
        long previous = first.reconnectAt;
        first.smartPresentation = true;
        first.islandDispatched = true;
        first.resetReconnect();
        first.beginReconnect(100);
        if (first.reconnectAt == previous || second.reconnectAt != previous
                || first.smartPresentation || first.islandDispatched) {
            throw new AssertionError("Reconnect did not invalidate only the old session");
        }
    }

    private static void verifyRuntimeAncDecoding() throws Exception {
        HexFormat hex = HexFormat.of();
        for (int mode = 0; mode <= 2; mode++) {
            if (BudsSession.decodeRuntimeNoiseMode(new byte[] {2, 9, (byte) mode}) != mode
                    || BudsSession.decodeRuntimeNoiseMode(new byte[] {3, 9, (byte) mode, 1}) != mode) {
                throw new AssertionError("Unexpected Buds 8 Lite ANC mode " + mode);
            }
        }
        for (String malformed : new String[] {"0109", "020903", "03090300", "030900"}) {
            try {
                BudsSession.decodeRuntimeNoiseMode(hex.parseHex(malformed));
                throw new AssertionError("Accepted incomplete or unknown ANC state: " + malformed);
            } catch (java.io.IOException expected) {
                // Unknown state must not be interpreted as Off or ANC.
            }
        }
    }

    private static void verifyXiaomiAncReports() {
        String[] reports = {"0000", "0104", "02"};
        for (int mode = 0; mode < reports.length; mode++) {
            if (XiaomiAncSession.parseReportedMode(reports[mode]) != mode) {
                throw new AssertionError("Incorrect Xiaomi ANC mode for " + reports[mode]);
            }
        }
        for (String value : new String[] {null, "", "0", "010", "0300", "010G"}) {
            if (XiaomiAncSession.parseReportedMode(value) != -1) {
                throw new AssertionError("Invalid Xiaomi ANC report accepted: " + value);
            }
        }
    }

    private static void verifyMiLinkAncMapping() {
        int[] expected = {1, 2, 0};
        for (int cardMode = 0; cardMode < expected.length; cardMode++) {
            int transport = HyperEarsMiLinkPort.daliTransportMode(cardMode);
            if (transport != expected[cardMode] || HyperEarsMiLinkPort.daliCardMode(transport) != cardMode) {
                throw new AssertionError("Incorrect Dali MiLink ANC mapping: " + cardMode);
            }
        }
        if (HyperEarsMiLinkPort.daliTransportMode(-1) != -1
                || HyperEarsMiLinkPort.daliCardMode(3) != -1) {
            throw new AssertionError("Unsupported modes must not silently map to off");
        }
    }

    private static void verifyMiLinkCharging() {
        List<Integer> stock = Arrays.asList(95, 100, 100, 0, 1, 1);
        List<Integer> outOfCase = Arrays.asList(95, 100, 100, 0, 0, 0);
        if (!outOfCase.equals(MiLinkBattery.merge(stock, new int[] {100, 100, -1}, 350))) {
            throw new AssertionError("MiLink kept the charging flags after removing the earbuds");
        }
        List<Integer> retained = Arrays.asList(95, 100, 100, 0, 0, 0);
        if (!retained.equals(MiLinkBattery.merge(java.util.Collections.emptyList(),
                new int[] {100, 100, -1}, 600, new int[] {100, 100, 95}))) {
            throw new AssertionError("Missing case telemetry must preserve the last valid case percentage");
        }
        if (!retained.equals(MiLinkBattery.merge(java.util.Collections.emptyList(),
                new int[] {228, 228, 223}, 13000, new int[] {100, 100, 95}))) {
            throw new AssertionError("Retained battery percentages must not retain charge flags");
        }
        if (stock != MiLinkBattery.merge(stock, new int[] {228, 228, 95}, MiLinkBattery.MAX_AGE_MS + 1)) {
            throw new AssertionError("MiLink replaced live readings with an expired sample");
        }
    }

    private static void expectBattery(byte[] info, int left, int right, int box) {
        BudsSession.BatteryLevels levels = BudsSession.decodeBattery(info);
        if (levels.left != left || levels.right != right || levels.box != box) {
            throw new AssertionError(levels);
        }
    }
    private static void expect(String expected, byte[] actual) {
        if (!Arrays.equals(HexFormat.of().parseHex(expected), actual)) {
            throw new AssertionError(HexFormat.of().formatHex(actual) + " != " + expected);
        }
    }
}
