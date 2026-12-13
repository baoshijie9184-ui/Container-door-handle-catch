package com.ruanzhu.doorhandle.module.detection.config;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class VisionSignatures {
    public static final String HEADER = "vision-hmac-v1";

    private VisionSignatures() {}

    public static byte[] sign(String key, String purpose, byte[] body) {
        byte[] secret = key.getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) throw new IllegalStateException("DETECTION_EVENT_KEY requires at least 32 bytes");
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret,"HmacSHA256"));
            mac.update(purpose.getBytes(StandardCharsets.UTF_8));
            mac.update((byte)0);
            return mac.doFinal(body);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Cannot authenticate vision event", error);
        }
    }
}
