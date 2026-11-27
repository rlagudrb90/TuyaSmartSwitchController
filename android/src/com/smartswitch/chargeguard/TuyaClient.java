package com.smartswitch.chargeguard;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Minimal Tuya LAN client for protocol 3.3 and 3.4 (port of tools/tuya_local.py). */
public class TuyaClient implements Closeable {
    private static final int CONTROL = 0x07, DP_QUERY = 0x0A;
    private static final int SESS_START = 0x03, SESS_RESP = 0x04, SESS_FINISH = 0x05;
    private static final int CONTROL_NEW = 0x0D, DP_QUERY_NEW = 0x10;
    private static final int TIMEOUT_MS = 5000;
    private static final SecureRandom RNG = new SecureRandom();

    private final String devId, ip, version;
    private final byte[] realKey;
    private byte[] key;
    private Socket sock;
    private DataInputStream in;
    private OutputStream out;
    private int seq = 1;

    public TuyaClient(String devId, String ip, String localKey, String version) {
        this.devId = devId;
        this.ip = ip;
        this.version = version;
        this.realKey = localKey.getBytes(StandardCharsets.ISO_8859_1);
        this.key = realKey;
    }

    public void connect() throws IOException, GeneralSecurityException {
        sock = new Socket();
        sock.connect(new InetSocketAddress(ip, 6668), TIMEOUT_MS);
        sock.setSoTimeout(TIMEOUT_MS);
        in = new DataInputStream(sock.getInputStream());
        out = sock.getOutputStream();
        key = realKey;
        if ("3.4".equals(version)) negotiate();
    }

    @Override
    public void close() {
        try {
            if (sock != null) sock.close();
        } catch (IOException ignored) {
        }
        sock = null;
    }

    /** @return current state of switch dp 1, or null if not reported. */
    public Boolean getSwitch() throws Exception {
        JSONObject r;
        if ("3.3".equals(version)) {
            JSONObject q = new JSONObject();
            String t = String.valueOf(System.currentTimeMillis() / 1000);
            q.put("gwId", devId).put("devId", devId).put("uid", devId).put("t", t);
            r = request(DP_QUERY, q);
        } else {
            r = request(DP_QUERY_NEW, new JSONObject());
        }
        return switchFrom(r);
    }

    /** @return state reported back by the device after the command, or null. */
    public Boolean setSwitch(boolean on) throws Exception {
        JSONObject dps = new JSONObject().put("1", on);
        JSONObject r;
        long t = System.currentTimeMillis() / 1000;
        if ("3.3".equals(version)) {
            JSONObject q = new JSONObject();
            q.put("devId", devId).put("uid", devId).put("t", String.valueOf(t)).put("dps", dps);
            r = request(CONTROL, q);
        } else {
            JSONObject q = new JSONObject();
            q.put("protocol", 5).put("t", t).put("data", new JSONObject().put("dps", dps));
            r = request(CONTROL_NEW, q);
        }
        return switchFrom(r);
    }

    private static Boolean switchFrom(JSONObject r) {
        if (r == null) return null;
        JSONObject dps = r.optJSONObject("dps");
        if (dps == null) {
            JSONObject data = r.optJSONObject("data");
            if (data != null) dps = data.optJSONObject("dps");
        }
        if (dps == null || !dps.has("1")) return null;
        return dps.optBoolean("1");
    }

    // ---------------- protocol ----------------
    private void negotiate() throws IOException, GeneralSecurityException {
        byte[] hex = new byte[8];
        RNG.nextBytes(hex);
        byte[] localNonce = toHex(hex).getBytes(StandardCharsets.US_ASCII); // 16 bytes
        send(SESS_START, ecb(key, pad(localNonce), true));
        Msg m = recv();
        byte[] plain = unpad(ecb(key, m.payload, false));
        if (m.cmd != SESS_RESP || plain.length < 48)
            throw new IOException("session negotiation failed cmd=" + m.cmd + " len=" + plain.length);
        byte[] remote = Arrays.copyOfRange(plain, 0, 16);
        byte[] theirMac = Arrays.copyOfRange(plain, 16, 48);
        if (!MessageDigest.isEqual(theirMac, hmac(key, localNonce)))
            throw new IOException("session HMAC mismatch (wrong local key?)");
        send(SESS_FINISH, ecb(key, pad(hmac(key, remote)), true));
        byte[] x = new byte[16];
        for (int i = 0; i < 16; i++) x[i] = (byte) (localNonce[i] ^ remote[i]);
        key = ecb(realKey, x, true);
    }

    private JSONObject request(int cmd, JSONObject obj) throws IOException, GeneralSecurityException, JSONException {
        send(cmd, encode(cmd, obj.toString().getBytes(StandardCharsets.UTF_8)));
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            Msg m = recv();
            JSONObject r = decode(m.payload);
            if (r != null) return r;
        }
        throw new IOException("no reply");
    }

    private static boolean noHeader(int cmd) {
        return cmd == DP_QUERY || cmd == DP_QUERY_NEW || cmd == 0x09 || cmd == 0x12
                || cmd == SESS_START || cmd == SESS_RESP || cmd == SESS_FINISH;
    }

    private byte[] encode(int cmd, byte[] raw) throws GeneralSecurityException {
        if ("3.4".equals(version)) {
            if (!noHeader(cmd)) raw = concat(verHeader("3.4"), raw);
            return ecb(key, pad(raw), true);
        }
        byte[] enc = ecb(key, pad(raw), true);
        if (!noHeader(cmd)) enc = concat(verHeader("3.3"), enc);
        return enc;
    }

    private JSONObject decode(byte[] payload) throws GeneralSecurityException {
        if (payload.length == 0) return null;
        if (startsWith(payload, "3.3")) payload = Arrays.copyOfRange(payload, 15, payload.length);
        if (payload.length % 16 != 0) return null;
        byte[] plain = unpad(ecb(key, payload, false));
        if (startsWith(plain, "3.3") || startsWith(plain, "3.4"))
            plain = Arrays.copyOfRange(plain, 15, plain.length);
        String s = new String(plain, StandardCharsets.UTF_8);
        int a = s.indexOf('{'), b = s.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            return new JSONObject(s.substring(a, b + 1));
        } catch (JSONException e) {
            return null;
        }
    }

    private void send(int cmd, byte[] payload) throws IOException, GeneralSecurityException {
        boolean v34 = "3.4".equals(version);
        int trailer = v34 ? 36 : 8;
        ByteBuffer h = ByteBuffer.allocate(16);
        h.putInt(0x55AA).putInt(seq++).putInt(cmd).putInt(payload.length + trailer);
        byte[] head = concat(h.array(), payload);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.write(head);
        if (v34) {
            bos.write(hmac(key, head));
        } else {
            CRC32 crc = new CRC32();
            crc.update(head);
            bos.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
        }
        bos.write(new byte[]{0, 0, (byte) 0xAA, 0x55});
        out.write(bos.toByteArray());
        out.flush();
    }

    private Msg recv() throws IOException, GeneralSecurityException {
        byte[] header = new byte[16];
        in.readFully(header);
        ByteBuffer h = ByteBuffer.wrap(header);
        int prefix = h.getInt();
        h.getInt(); // seq
        int cmd = h.getInt();
        int len = h.getInt();
        if (prefix != 0x55AA) throw new IOException("bad prefix " + Integer.toHexString(prefix));
        if (len < 8 || len > 65536) throw new IOException("bad length " + len);
        byte[] body = new byte[len];
        in.readFully(body);
        boolean v34 = "3.4".equals(version);
        int trailer = v34 ? 36 : 8;
        byte[] payload = Arrays.copyOfRange(body, 0, len - trailer);
        if (v34) {
            byte[] mac = Arrays.copyOfRange(body, len - trailer, len - 4);
            if (!MessageDigest.isEqual(mac, hmac(key, concat(header, payload))))
                throw new IOException("HMAC mismatch (wrong key or version)");
        }
        if (payload.length >= 4 && payload[0] == 0 && payload[1] == 0 && payload[2] == 0)
            payload = Arrays.copyOfRange(payload, 4, payload.length); // return code
        return new Msg(cmd, payload);
    }

    private static final class Msg {
        final int cmd;
        final byte[] payload;

        Msg(int cmd, byte[] payload) {
            this.cmd = cmd;
            this.payload = payload;
        }
    }

    // ---------------- crypto helpers ----------------
    private static byte[] ecb(byte[] k, byte[] data, boolean encrypt) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
        c.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"));
        return c.doFinal(data);
    }

    private static byte[] hmac(byte[] k, byte[] data) throws GeneralSecurityException {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(k, "HmacSHA256"));
        return m.doFinal(data);
    }

    private static byte[] pad(byte[] d) {
        int p = 16 - d.length % 16;
        byte[] r = Arrays.copyOf(d, d.length + p);
        Arrays.fill(r, d.length, r.length, (byte) p);
        return r;
    }

    private static byte[] unpad(byte[] d) {
        if (d.length == 0) return d;
        int p = d[d.length - 1] & 0xFF;
        if (p < 1 || p > 16 || p > d.length) return d;
        for (int i = d.length - p; i < d.length; i++) if ((d[i] & 0xFF) != p) return d;
        return Arrays.copyOf(d, d.length - p);
    }

    private static byte[] verHeader(String v) {
        return Arrays.copyOf(v.getBytes(StandardCharsets.US_ASCII), 15);
    }

    private static boolean startsWith(byte[] d, String s) {
        byte[] p = s.getBytes(StandardCharsets.US_ASCII);
        if (d.length < p.length) return false;
        for (int i = 0; i < p.length; i++) if (d[i] != p[i]) return false;
        return true;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
