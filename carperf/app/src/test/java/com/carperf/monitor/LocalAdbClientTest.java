package com.carperf.monitor;

import org.junit.Test;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LocalAdbClientTest {

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private static final class Packet {
        int cmd;
        int arg0;
        int arg1;
        byte[] payload;
    }

    private static KeyPair genKey() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    @Test
    public void handshakeAuthAndShellAgainstMockAdbd() throws Exception {
        KeyPair keyPair = genKey();
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        int port = server.getLocalPort();
        AtomicReference<Throwable> serverError = new AtomicReference<>();

        Thread serverThread = new Thread(() -> {
            try (Socket s = server.accept()) {
                s.setSoTimeout(6000);
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();

                byte[] token = new byte[20];
                for (int i = 0; i < token.length; i++) {
                    token[i] = (byte) (i + 1);
                }

                Packet p = readPacket(in);
                assertEquals(A_CNXN, p.cmd);

                // 未知密钥：先发 token，客户端返回签名后再次发 token，客户端应回传公钥
                writePacket(out, A_AUTH, 1, 0, token);
                p = readPacket(in);
                assertEquals(A_AUTH, p.cmd);
                assertEquals(2, p.arg0);
                assertEquals(256, p.payload.length);
                Signature verifier = Signature.getInstance("SHA1withRSA");
                verifier.initVerify(keyPair.getPublic());
                verifier.update(token);
                assertTrue(verifier.verify(p.payload));

                writePacket(out, A_AUTH, 1, 0, token);
                p = readPacket(in);
                assertEquals(A_AUTH, p.cmd);
                assertEquals(3, p.arg0);
                assertPublicKeyPayload(p.payload, (RSAPublicKey) keyPair.getPublic());

                // 模拟用户点击“始终允许”
                writePacket(out, A_CNXN, 256 * 1024, 0x01000000,
                        "device::\0".getBytes(StandardCharsets.UTF_8));
                p = readPacket(in);
                assertEquals(A_OPEN, p.cmd);
                int localId = p.arg0;
                String service = new String(p.payload, StandardCharsets.UTF_8);
                assertTrue(service.startsWith("shell:echo hi"));

                int remoteId = 77;
                writePacket(out, A_OKAY, remoteId, localId, null);
                writePacket(out, A_WRTE, remoteId, localId, "granted\n".getBytes(StandardCharsets.UTF_8));
                p = readPacket(in);
                assertEquals(A_OKAY, p.cmd);
                assertEquals(localId, p.arg0);
                assertEquals(remoteId, p.arg1);

                writePacket(out, A_CLSE, remoteId, localId, null);
                p = readPacket(in);
                assertEquals(A_CLSE, p.cmd);
                assertEquals(localId, p.arg0);
            } catch (Throwable t) {
                serverError.set(t);
            }
        });
        serverThread.start();

        AtomicInteger prompts = new AtomicInteger();
        LocalAdbClient.Result result = LocalAdbClient.runShell(port, keyPair, "echo hi",
                5000, 5000, prompts::incrementAndGet, null);
        serverThread.join(5000);
        server.close();

        assertNull("mock server error: " + serverError.get(), serverError.get());
        assertTrue("expected success, got " + result.errorCode + " " + result.errorMessage, result.ok);
        assertEquals("granted\n", result.output);
        assertTrue(result.authPrompted);
        assertEquals(1, prompts.get());
    }

    @Test
    public void connectFailureReturnsConnectFailed() throws Exception {
        ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        int port = tmp.getLocalPort();
        tmp.close();
        LocalAdbClient.Result result = LocalAdbClient.runShell(port, genKey(), "echo hi",
                500, 500, null, null);
        assertTrue(!result.ok);
        assertEquals("CONNECT_FAILED", result.errorCode);
    }

    private static void assertPublicKeyPayload(byte[] payload, RSAPublicKey pub) {
        String text = new String(payload, StandardCharsets.ISO_8859_1);
        int space = text.indexOf(' ');
        assertTrue(space > 0);
        assertTrue(text.endsWith(" carperf@android\0"));
        byte[] blob = Base64.getDecoder().decode(text.substring(0, space));
        assertEquals(524, blob.length);
        ByteBuffer bb = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(64, bb.getInt());
        bb.getInt(); // n0inv
        byte[] nLe = new byte[256];
        bb.get(nLe);
        bb.get(new byte[256]); // rr
        assertEquals(65537, bb.getInt());
        byte[] nBe = new byte[256];
        for (int i = 0; i < nLe.length; i++) {
            nBe[i] = nLe[nLe.length - 1 - i];
        }
        assertEquals(pub.getModulus(), new BigInteger(1, nBe));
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
        if (payload != null) {
            out.write(payload);
        }
        out.flush();
    }

    private static Packet readPacket(InputStream in) throws IOException {
        byte[] header = new byte[24];
        int off = 0;
        while (off < 24) {
            int n = in.read(header, off, 24 - off);
            if (n < 0) {
                throw new EOFException();
            }
            off += n;
        }
        ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        Packet p = new Packet();
        p.cmd = h.getInt(0);
        p.arg0 = h.getInt(4);
        p.arg1 = h.getInt(8);
        int len = h.getInt(12);
        p.payload = new byte[len];
        int read = 0;
        while (read < len) {
            int n = in.read(p.payload, read, len - read);
            if (n < 0) {
                throw new EOFException();
            }
            read += n;
        }
        return p;
    }
}
