package com.carperf.monitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** 本机无线 ADB 一键授权：生成并保存 RSA 密钥，通过 127.0.0.1 的 adbd 执行授权命令。 */
public final class LocalAdbAuthorizer {

    private static final String PREF_NAME = "carperf_local_adb";
    private static final String KEY_PRIV = "rsa_priv";
    private static final String KEY_PUB = "rsa_pub";
    private static final int[] PORTS = {5555, 5556, 5557, 5558, 5559, 5560};
    private static final int AUTH_TIMEOUT_MS = 90_000;
    private static final int SHELL_TIMEOUT_MS = 8_000;

    private LocalAdbAuthorizer() {
    }

    public static LocalAdbClient.Result authorizeAll(Context context,
                                                    LocalAdbClient.AuthListener listener,
                                                    LocalAdbClient.CancelCheck cancel) {
        KeyPair keyPair;
        try {
            keyPair = loadOrCreateKeyPair(context);
        } catch (Throwable t) {
            return error("KEY_FAILED", "生成本机 ADB 密钥失败: " + t.getMessage());
        }
        String script = buildAuthorizeScript(context);
        LocalAdbClient.Result last = null;
        for (int port : PORTS) {
            if (cancel != null && cancel.isCancelled()) {
                return error("CANCELLED", "已取消");
            }
            LocalAdbClient.Result r = LocalAdbClient.runShell(port, keyPair, script,
                    AUTH_TIMEOUT_MS, SHELL_TIMEOUT_MS, listener, cancel);
            if ("CONNECT_FAILED".equals(r.errorCode)) {
                last = r;
                continue;
            }
            return r;
        }
        String extra = last != null ? last.errorMessage : "";
        return error("CONNECT_FAILED",
                "未能连接本机 ADB 服务（已尝试端口 5555–5560）。请确认车机已开启无线 ADB / 网络调试，且端口为默认 5555。"
                        + (extra.isEmpty() ? "" : "\n" + extra));
    }

    public static String buildAuthorizeScript(Context context) {
        String pkg = context.getPackageName();
        StringBuilder sb = new StringBuilder();
        sb.append("appops set ").append(pkg).append(" SYSTEM_ALERT_WINDOW allow; ");
        sb.append("appops set ").append(pkg).append(" GET_USAGE_STATS allow; ");
        sb.append("pm grant ").append(pkg).append(" android.permission.DUMP; ");
        if (Build.VERSION.SDK_INT <= 28) {
            sb.append("pm grant ").append(pkg).append(" android.permission.WRITE_EXTERNAL_STORAGE; ");
        }
        sb.append("dumpsys deviceidle whitelist +").append(pkg);
        return sb.toString();
    }

    private static LocalAdbClient.Result error(String code, String message) {
        return LocalAdbClient.Result.error(code, message, false);
    }

    private static KeyPair loadOrCreateKeyPair(Context context) throws Exception {
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String priv = sp.getString(KEY_PRIV, null);
        String pub = sp.getString(KEY_PUB, null);
        if (priv != null && pub != null) {
            try {
                KeyFactory kf = KeyFactory.getInstance("RSA");
                PrivateKey privateKey = kf.generatePrivate(
                        new PKCS8EncodedKeySpec(Base64.getDecoder().decode(priv)));
                PublicKey publicKey = kf.generatePublic(
                        new X509EncodedKeySpec(Base64.getDecoder().decode(pub)));
                return new KeyPair(publicKey, privateKey);
            } catch (Throwable ignored) {
                // 密钥损坏则重新生成
            }
        }
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        KeyPair kp = gen.generateKeyPair();
        sp.edit()
                .putString(KEY_PRIV, Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()))
                .putString(KEY_PUB, Base64.getEncoder().encodeToString(kp.getPublic().getEncoded()))
                .apply();
        return kp;
    }
}
