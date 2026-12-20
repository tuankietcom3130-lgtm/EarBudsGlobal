// SPDX-License-Identifier: GPL-3.0-only
// Protocol and model profile adapted from BudsLink's redmiBudsSocket.js and RedmiBuds8Lite.js.
package io.github.dalibuds;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;

final class BudsSession implements EarbudConnection {
    private static final UUID SERVICE = UUID.fromString("0000fd2d-0000-1000-8000-00805f9b34fb");
    private static final int PHONE_REQUEST = 0xc4;
    private static final int RESPONSE = 0x04;
    private static final int EARBUDS_RESPONSE = 0x07;
    private static final int GET_INFO = 0x02;
    private static final int BATTERY_INFO = 0x07;
    private static final int GET_RUNTIME = 0x09;
    private static final int REPORT_STATUS = 0x0e;
    private static final int CHALLENGE = 0x50;
    private static final int CONFIRM = 0x51;
    private static final int SET_CONFIG = 0xf2;
    private static final int GET_CONFIG = 0xf3;
    private static final int NOTIFY_CONFIG = 0xf4;
    private static final int ANC = 0x0b;
    private static final int EQ = 0x07;
    private static final int EQ_CURVE = 0x37;
    static final int[] FREQUENCIES = {62, 125, 250, 500, 1000, 2000, 4000, 8000, 12000, 16000};

    private final BluetoothSocket socket;
    private DataInputStream input;
    private OutputStream output;
    private int sequence;
    private byte[] deviceInfo;

    BudsSession(BluetoothDevice device) throws IOException {
        socket = device.createInsecureRfcommSocketToServiceRecord(SERVICE);
    }

    @Override public void open() throws IOException {
        socket.connect();
        input = new DataInputStream(socket.getInputStream());
        output = socket.getOutputStream();
        authenticate();
        deviceInfo = request(GET_INFO, 255, 255, 255, 255).data;
        byte[] ids = findTlv(deviceInfo, 3);
        if (ids.length != 4 || word(ids, 0) != 0x2717
                || (word(ids, 2) != 0x50ee && word(ids, 2) != 0x50ef)) {
            throw new IOException("Tai nghe không báo đúng mã Buds 8 Lite");
        }
    }

    @Override public BatteryLevels readBatteryLevels() throws IOException {
        BatteryLevels levels = decodeBattery(deviceInfo);
        if (levels.left >= 0 && levels.right >= 0 && levels.box >= 0) return levels;
        try {
            BatteryLevels fresh = decodeBattery(request(GET_INFO, 255, 255, 255, 255).data);
            return new BatteryLevels(fresh.left >= 0 ? fresh.left : levels.left,
                    fresh.right >= 0 ? fresh.right : levels.right,
                    fresh.box >= 0 ? fresh.box : levels.box);
        } catch (IOException error) {
            if (levels.hasReadings()) return levels;
            throw error;
        }
    }

    static BatteryLevels decodeBattery(byte[] info) {
        byte[] values = findTlv(info, BATTERY_INFO);
        return values.length < 3 ? new BatteryLevels(-1, -1, -1)
                : new BatteryLevels(batteryByte(values[0]), batteryByte(values[1]), batteryByte(values[2]));
    }

    private static int batteryByte(byte value) {
        int raw = value & 255;
        return (raw & 127) <= 100 ? raw : -1;
    }

    private void authenticate() throws IOException {
        byte[] challenge = new byte[16];
        new SecureRandom().nextBytes(challenge);
        send(PHONE_REQUEST, CHALLENGE, nextSequence(), challengePayload(challenge));
        for (int i = 0; i < 20; i++) {
            Packet packet = read();
            if (packet.opcode == CHALLENGE) {
                if (packet.data.length != 17) {
                    throw new IOException("Xác thực tai nghe thất bại");
                }
                if (packet.isResponse()) {
                    if (!Arrays.equals(Arrays.copyOfRange(packet.data, 1, 17), Challenge.response(challenge))) {
                        throw new IOException("Tai nghe trả mã xác thực không khớp");
                    }
                    send(PHONE_REQUEST, CONFIRM, nextSequence(), bytes(1, 0));
                } else {
                    byte[] remote = Arrays.copyOfRange(packet.data, 1, 17);
                    send(RESPONSE, CHALLENGE, packet.sequence, challengePayload(Challenge.response(remote)));
                }
            } else if (packet.opcode == CONFIRM && !packet.isResponse()) {
                send(RESPONSE, CONFIRM, packet.sequence, bytes(1));
                return;
            }
        }
        throw new IOException("Tai nghe không hoàn tất xác thực");
    }

    @Override public int readNoiseMode() throws IOException {
        return decodeRuntimeNoiseMode(request(GET_RUNTIME, 255, 255, 255, 255).data);
    }

    static int decodeRuntimeNoiseMode(byte[] payload) throws IOException {
        byte[] noise = findTlv(payload, 9);
        // BudsLink's runtime ANC report contains the mode followed by its strength.
        if (noise.length < 2) throw new IOException("Tai nghe không trả đủ trạng thái chống ồn");
        int mode = noise[0] & 255;
        if (mode > 2) throw new IOException("Chế độ chống ồn chưa được nhận diện");
        return mode;
    }

    @Override public void setNoiseMode(int mode) throws IOException {
        if (mode < 0 || mode > 2) throw new IllegalArgumentException("Noise mode");
        setConfig(ANC, mode, 0);
        for (int attempt = 0; attempt < 3; attempt++) {
            if (readNoiseMode() == mode) return;
            if (attempt < 2) {
                try {
                    Thread.sleep(100L * (attempt + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Đã ngắt chờ xác nhận chế độ", interrupted);
                }
            }
        }
        throw new IOException("Tai nghe chưa xác nhận chế độ");
    }

    @Override public int readEq() throws IOException {
        return config(EQ, 1)[0] & 255;
    }

    @Override public void setEq(int preset) throws IOException {
        if (preset != 0 && preset != 1 && preset != 5 && preset != 6 && preset != 7 && preset != 10) {
            throw new IllegalArgumentException("EQ preset");
        }
        setConfig(EQ, preset);
        if (readEq() != preset) throw new IOException("Tai nghe chưa xác nhận EQ");
    }

    @Override public int[] readCurve() throws IOException {
        byte[] data = config(EQ_CURVE, 37);
        int[] curve = new int[FREQUENCIES.length];
        for (int i = 0; i < curve.length; i++) {
            int value = data[9 + 3 * i] & 255;
            curve[i] = value >= 129 ? 128 - value : value;
        }
        return curve;
    }

    @Override public void setCurve(int[] curve) throws IOException {
        if (curve.length != FREQUENCIES.length) throw new IllegalArgumentException("EQ bands");
        // The last two tuning points use 12000 and 16000 Hz in BudsLink.
        int[] data = new int[4 + 3 * curve.length];
        data[0] = 5;
        data[1] = data[2] = 1;
        data[3] = curve.length;
        for (int i = 0; i < curve.length; i++) {
            if (curve[i] < -6 || curve[i] > 6) throw new IllegalArgumentException("EQ gain");
            int offset = 4 + 3 * i;
            data[offset] = FREQUENCIES[i] >>> 8;
            data[offset + 1] = FREQUENCIES[i] & 255;
            data[offset + 2] = curve[i] < 0 ? 128 - curve[i] : curve[i];
        }
        setEq(10);
        setConfig(EQ_CURVE, data);
        if (!Arrays.equals(curve, readCurve())) throw new IOException("Tai nghe chưa xác nhận EQ tùy chỉnh");
    }

    private byte[] config(int id, int minimumSize) throws IOException {
        byte[] data = request(GET_CONFIG, 0, id).data;
        if (data.length < minimumSize + 3 || (data[2] & 255) != id) {
            throw new IOException("Tai nghe không trả cấu hình đã yêu cầu");
        }
        return Arrays.copyOfRange(data, 3, data.length);
    }

    private void setConfig(int id, int... values) throws IOException {
        int[] data = new int[values.length + 3];
        data[0] = values.length + 2;
        data[2] = id;
        System.arraycopy(values, 0, data, 3, values.length);
        send(PHONE_REQUEST, SET_CONFIG, nextSequence(), bytes(data));
        // BudsLink advances past unacknowledged writes after 250 ms. The following
        // readback checks the result, independently of the optional SET response.
        try {
            Thread.sleep(250);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Đã dừng thao tác", interrupted);
        }
    }

    private Packet request(int opcode, int... data) throws IOException {
        int requestSequence = nextSequence();
        send(PHONE_REQUEST, opcode, requestSequence, bytes(data));
        for (int i = 0; i < 40; i++) {
            Packet packet = read();
            if (packet.isResponse() && packet.opcode == opcode && packet.sequence == requestSequence) return packet;
            if (!packet.isResponse() && (packet.opcode == NOTIFY_CONFIG || packet.opcode == REPORT_STATUS)) {
                send(RESPONSE, packet.opcode, packet.sequence, new byte[0]);
            }
        }
        throw new IOException("Không nhận phản hồi cho thao tác");
    }

    private int nextSequence() {
        return sequence++ & 255;
    }

    static byte[] frame(int type, int opcode, int sequence, byte[] data) {
        boolean request = (type & 128) != 0;
        int length = data.length + (request ? 1 : 2);
        byte[] frame = new byte[length + 8];
        frame[0] = (byte) 0xfe;
        frame[1] = (byte) 0xdc;
        frame[2] = (byte) 0xba;
        frame[3] = (byte) type;
        frame[4] = (byte) opcode;
        frame[5] = (byte) (length >>> 8);
        frame[6] = (byte) length;
        int at = request ? 7 : 8;
        frame[at] = (byte) sequence;
        System.arraycopy(data, 0, frame, at + 1, data.length);
        frame[frame.length - 1] = (byte) 0xef;
        return frame;
    }

    private void send(int type, int opcode, int sequence, byte[] data) throws IOException {
        output.write(frame(type, opcode, sequence, data));
        output.flush();
    }

    private Packet read() throws IOException {
        int sync = 0;
        for (int i = 0; i < 8192; i++) {
            int value = input.readUnsignedByte();
            sync = ((sync << 8) | value) & 0xffffff;
            if (sync != 0xfedcba) continue;
            int type = input.readUnsignedByte();
            int opcode = input.readUnsignedByte();
            int length = input.readUnsignedShort();
            boolean request = (type & 128) != 0;
            int overhead = request ? 1 : 2;
            if (length < overhead || length > 4096) throw new IOException("Gói Bluetooth sai kích thước");
            if (!request) input.readUnsignedByte();
            int seq = input.readUnsignedByte();
            byte[] data = new byte[length - overhead];
            input.readFully(data);
            if (input.readUnsignedByte() != 0xef) throw new IOException("Gói Bluetooth thiếu byte kết thúc");
            return new Packet(type, opcode, seq, data);
        }
        throw new IOException("Không tìm thấy gói giao thức Buds");
    }

    private static byte[] findTlv(byte[] data, int wanted) {
        for (int i = 0; i + 1 < data.length;) {
            int size = data[i] & 255;
            if (size < 1 || i + size >= data.length) break;
            if ((data[i + 1] & 255) == wanted) return Arrays.copyOfRange(data, i + 2, i + size + 1);
            i += size + 1;
        }
        return new byte[0];
    }

    private static byte[] challengePayload(byte[] value) {
        byte[] result = new byte[value.length + 1];
        result[0] = 1;
        System.arraycopy(value, 0, result, 1, value.length);
        return result;
    }

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) result[i] = (byte) values[i];
        return result;
    }

    private static int word(byte[] data, int at) {
        return ((data[at] & 255) << 8) | (data[at + 1] & 255);
    }

    @Override public void close() throws IOException {
        socket.close();
    }

    private static final class Packet {
        final int type, opcode, sequence;
        final byte[] data;
        Packet(int type, int opcode, int sequence, byte[] data) {
            this.type = type;
            this.opcode = opcode;
            this.sequence = sequence;
            this.data = data;
        }
        boolean isResponse() {
            return type == RESPONSE || type == EARBUDS_RESPONSE;
        }
    }
}
