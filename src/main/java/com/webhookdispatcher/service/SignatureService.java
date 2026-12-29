package com.webhookdispatcher.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * Signs and verifies webhook payloads using HMAC-SHA256 ({@code X-Webhook-Signature}).
 * <p>
 * Signatures are formatted as {@code sha256=<64-char-lowercase-hex>} and verified in
 * constant time using {@link MessageDigest#isEqual(byte[], byte[])}.
 */
@Service
public class SignatureService {

    public static final String SIGNATURE_HEADER = "X-Webhook-Signature";
    public static final String SIGNATURE_PREFIX = "sha256=";
    private static final String HMAC_SHA256_ALGORITHM = "HmacSHA256";
    private static final HexFormat HEX_FORMAT = HexFormat.of();

    /**
     * Computes an HMAC-SHA256 signature for the given raw webhook payload.
     */
    public String sign(String payload, String secretKey) {
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalArgumentException("secretKey must not be null or blank");
        }

        byte[] digest = computeHmac(payload, secretKey);
        return SIGNATURE_PREFIX + HEX_FORMAT.formatHex(digest);
    }

    /**
     * Verifies a received {@code X-Webhook-Signature} header value in constant time.
     * Returns {@code false} rather than throwing when the signature header is missing or malformed.
     */
    public boolean verify(String payload, String secretKey, String providedSignature) {
        if (payload == null || secretKey == null || secretKey.isBlank()) {
            return false;
        }
        if (providedSignature == null || providedSignature.isBlank()) {
            return false;
        }
        String candidate = providedSignature.trim();
        if (!candidate.startsWith(SIGNATURE_PREFIX)) {
            return false;
        }

        String expected = sign(payload, secretKey);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        byte[] candidateBytes = candidate.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, candidateBytes);
    }

    private byte[] computeHmac(String payload, String secretKey) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256_ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(
                    secretKey.getBytes(StandardCharsets.UTF_8),
                    HMAC_SHA256_ALGORITHM
            );
            mac.init(keySpec);
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }
}
