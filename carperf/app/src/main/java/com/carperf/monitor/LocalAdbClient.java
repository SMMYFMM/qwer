package com.carperf.monitor;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/**
 * 极简 ADB 客户端：连接本机 adbd（127.0.0.1:5555 等），完成 CNXN/AUTH 握手后执行一条 shell 命令。
 * 用于 App 在车机开启无线 ADB 时自行完成授权，不依赖电脑、root 或 Shizuku。
 */
public final class LocalAdbClient {

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_RSAPUBLICKEY = 3;

    private static final int ADB_VERSION = 0x01000000;
    private static final int MAX_PAYLOAD = 256 * 1024;
    private static final int MAX_READ_PAYLOAD = 8 * 1024 * 1024;

    private LocalAdbClient() {
    }

    public interface AuthListener {
        void onAuthPrompt();
    }

    public interface CancelCheck {
        boolean isCancelled();
    }

    public static final class Result {
        public boolean ok;
        public boolean authPrompted;
        public String output = "";
        public String errorCode = "";
        public String errorMessage = "";

        static Result success(String output, boolean prompted) {
            Result r = new Result();
            r.ok = true;
            r.authPrompted = prompted;
            r.output = output == null ? "" : output;
            return r;
        }

        static Result error(String code, String message, boolean prompted) {
            Result r = new Result();
            r.ok = false;
            r.errorCode = code == null ? "" : code;
            r.errorMessage = message == null ? "" : message;
            r.authPrompted = prompted;
            return r;
        }
    }

    private static final class Packet {
        int cmd;
        int arg0;
        int arg1;
        byte[] payload;
    }

    /**
     * 连接本机 adbd 并执行 shell 命令。所有失败都以 Result 返回，不抛异常。
     * errorCode=CONNECT_FAILED 表示端口未监听，可尝试下一个端口。
     */
    public static Result runShell(int port, KeyPair keyPair, String command,
                                  int authTimeoutMs, int shellTimeoutMs,
                                  AuthListener listener, CancelCheck cancel) {
        Socket socket = new Socket();
        try {
            InetSocketAddress addr = new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port);
            socket.connect(addr, 800);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(1000);
        } catch (IOException e) {
            closeQuietly(socket);
            return Result.error("CONNECT_FAILED", "无法连接 127.0.0.1:" + port + "（" + e.getMessage() + "）", false);
        }
        boolean prompted = false;
        boolean connected = false;
        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            writePacket(out, A_CNXN, MAX_PAYLOAD, ADB_VERSION,
                    "host::\0".getBytes(StandardCharsets.UTF_8));

            long deadline = System.currentTimeMillis() + Math.max(1000, authTimeoutMs);
            boolean sentSignature = false;
            while (!connected && System.currentTimeMillis() < deadline) {
                if (cancel != null && cancel.isCancelled()) {
                    return Result.error("CANCELLED", "已取消", prompted);
                }
                Packet p = readPacket(in, 500);
                if (p == null) {
                    continue;
                }
                if (p.cmd == A_CNXN) {
                    connected = true;
                } else if (p.cmd == A_AUTH && p.arg0 == AUTH_TOKEN) {
                    if (!sentSignature) {
                        byte[] sig = signToken(keyPair.getPrivate(), p.payload);
                        writePacket(out, A_AUTH, AUTH_SIGNATURE, 0, sig);
                        sentSignature = true;
                    } else {
                        if (!prompted && listener != null) {
                            prompted = true;
                            try {
                                listener.onAuthPrompt();
                            } catch (Throwable ignored) {
                            }
                        }
                        prompted = true;
                        byte[] pub = publicKeyPayload(keyPair.getPublic());
                        writePacket(out, A_AUTH, AUTH_RSAPUBLICKEY, 0, pub);
                    }
                }
            }
            if (!connected) {
                return Result.error("AUTH_TIMEOUT",
                        prompted ? "等待车机确认授权超时（请在弹窗点“始终允许”）" : "连接 ADB 未完成授权，等待超时",
                        prompted);
            }

            int localId = 1;
            String service = "shell:" + command + "\0";
            writePacket(out, A_OPEN, localId, 0, service.getBytes(StandardCharsets.UTF_8));

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            int remoteId = 0;
            boolean opened = false;
            boolean closed = false;
            long shellDeadline = System.currentTimeMillis() + Math.max(1000, shellTimeoutMs);
            while (!closed && System.currentTimeMillis() < shellDeadline) {
                if (cancel != null && cancel.isCancelled()) {
                    return Result.error("CANCELLED", "已取消", prompted);
                }
                Packet p = readPacket(in, 500);
                if (p == null) {
                    continue;
                }
                if (p.cmd == A_OKAY && p.arg1 == localId) {
                    remoteId = p.arg0;
                    opened = true;
                } else if (p.cmd == A_WRTE && p.arg1 == localId) {
                    if (p.arg0 != 0) {
                        remoteId = p.arg0;
                    }
                    opened = true;
                    if (p.payload != null && p.payload.length > 0) {
                        output.write(p.payload);
                    }
                    writePacket(out, A_OKAY, localId, remoteId, null);
                } else if (p.cmd == A_CLSE && p.arg1 == localId) {
                    if (p.arg0 != 0) {
                        remoteId = p.arg0;
                    }
                    closed = true;
                }
            }
            try {
                writePacket(out, A_CLSE, localId, remoteId, null);
            } catch (Throwable ignored) {
            }
            if (!closed && !opened) {
                return Result.error("SHELL_TIMEOUT", "执行本地 ADB 命令超时", prompted);
            }
            String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
            return Result.success(text, prompted);
        } catch (EOFException e) {
            return Result.error(prompted ? "AUTH_FAILED" : "AUTH_FAILED",
                    prompted ? "授权被拒绝或连接被关闭" : "ADB 连接被关闭（" + e.getMessage() + "）", prompted);
        } catch (IOException e) {
            return Result.error(connected ? "SHELL_FAILED" : "AUTH_FAILED",
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), prompted);
        } catch (Throwable t) {
            return Result.error("PROTOCOL_ERROR",
                    t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage(), prompted);
        } finally {
            closeQuietly(socket);
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (Throwable ignored) {
        }
    }

    private static void writePacket(OutputStream out, int cmd, int arg0, int arg1, byte[] payload)
            throws IOException {
        int len = payload == null ? 0 : payload.length;
        int checksum = 0;
        if (payload != null) {
            for (byte b : payload) {
                checksum += (b & 0xff);
            }
        }
        ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(cmd);
        header.putInt(arg0);
        header.putInt(arg1);
        header.putInt(len);
        header.putInt(checksum);
        header.putInt(cmd ^ 0xffffffff);
        out.write(header.array());
        if (payload != null && len > 0) {
            out.write(payload);
        }
        out.flush();
    }

    private static Packet readPacket(InputStream in, int pollTimeoutMs) throws IOException {
        int first;
        try {
            first = in.read();
        } catch (SocketTimeoutException e) {
            return null;
        }
        if (first < 0) {
            throw new EOFException("ADB 连接已关闭");
        }
        byte[] header = new byte[24];
        header[0] = (byte) first;
        readFully(in, header, 1, 23);
        ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        Packet p = new Packet();
        p.cmd = h.getInt(0);
        p.arg0 = h.getInt(4);
        p.arg1 = h.getInt(8);
        int len = h.getInt(12);
        int magic = h.getInt(20);
        if (magic != (p.cmd ^ 0xffffffff)) {
            throw new IOException("ADB 协议校验失败");
        }
        if (len < 0 || len > MAX_READ_PAYLOAD) {
            throw new IOException("ADB 数据包长度异常: " + len);
        }
        p.payload = new byte[len];
        if (len > 0) {
            readFully(in, p.payload, 0, len);
        }
        return p;
    }

    private static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        while (len > 0) {
            int n = in.read(buf, off, len);
            if (n < 0) {
                throw new EOFException("ADB 连接已关闭");
            }
            off += n;
            len -= n;
        }
    }

    static byte[] signToken(PrivateKey key, byte[] token) throws Exception {
        Signature sig = Signature.getInstance("SHA1withRSA");
        sig.initSign(key);
        sig.update(token == null ? new byte[0] : token);
        return sig.sign();
    }

    static byte[] publicKeyPayload(PublicKey publicKey) throws Exception {
        byte[] blob = encodePublicKey((RSAPublicKey) publicKey);
        String encoded = Base64.getEncoder().encodeToString(blob);
        byte[] text = (encoded + " carperf@android").getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[text.length + 1];
        System.arraycopy(text, 0, payload, 0, text.length);
        payload[text.length] = 0;
        return payload;
    }

    /** 生成 adbd 认得的 RSAPublicKey 结构（小端），base64 后即可作为 AUTH RSAPUBLICKEY 载荷。 */
    public static byte[] encodePublicKey(RSAPublicKey key) {
        BigInteger n = key.getModulus();
        BigInteger e = key.getPublicExponent();
        int wordLen = (n.bitLength() + 31) / 32;
        int byteLen = wordLen * 4;
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0 = n.mod(r32);
        BigInteger inv;
        try {
            inv = n0.modInverse(r32);
        } catch (ArithmeticException ex) {
            inv = BigInteger.ONE;
        }
        int n0inv = r32.subtract(inv).intValue();
        BigInteger r = BigInteger.ONE.shiftLeft(byteLen * 8);
        BigInteger rr = r.multiply(r).mod(n);

        ByteBuffer buf = ByteBuffer.allocate(8 + byteLen * 2 + 4).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(wordLen);
        buf.putInt(n0inv);
        putLittleEndian(buf, n, byteLen);
        putLittleEndian(buf, rr, byteLen);
        buf.putInt(e.intValue());
        return buf.array();
    }

    private static void putLittleEndian(ByteBuffer buf, BigInteger value, int len) {
        byte[] be = value.toByteArray();
        for (int i = 0; i < len; i++) {
            int idx = be.length - 1 - i;
            buf.put(idx >= 0 ? be[idx] : (byte) 0);
        }
    }
}
