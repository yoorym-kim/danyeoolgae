package com.danyeoolgae.infra.push;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** RFC 8291 푸시 본문 암호화(aes128gcm). 받는 브라우저만 풀 수 있고 푸시 서버는 내용을 볼 수 없다. */
final class PushEncryption {
    private static final int RECORD_SIZE = 4096;
    /** 머리 86바이트, 구분 1바이트, 인증값 16바이트를 뺀 길이. */
    static final int MAX_PLAINTEXT = RECORD_SIZE - 86 - 1 - 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PushEncryption() {}

    static byte[] encrypt(byte[] plaintext, byte[] browserKey, byte[] auth) {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair once = g.generateKeyPair(); // 메시지마다 새로 만든다
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            return encrypt(plaintext, browserKey, auth, (ECPublicKey) once.getPublic(), (ECPrivateKey) once.getPrivate(), salt);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] encrypt(byte[] plaintext, byte[] browserKey, byte[] auth, ECPublicKey senderPublic, ECPrivateKey senderPrivate, byte[] salt)
        throws GeneralSecurityException {
        if (plaintext.length > MAX_PLAINTEXT) throw new IllegalArgumentException("푸시 본문이 너무 깁니다.");
        KeyAgreement ecdh = KeyAgreement.getInstance("ECDH");
        ecdh.init(senderPrivate);
        ecdh.doPhase(P256.publicKey(browserKey), true);
        byte[] sender = P256.raw(senderPublic);
        byte[] ikm = hkdf(auth, ecdh.generateSecret(), concat(ascii("WebPush: info\0"), browserKey, sender), 32);
        byte[] key = hkdf(salt, ikm, ascii("Content-Encoding: aes128gcm\0"), 16);
        byte[] nonce = hkdf(salt, ikm, ascii("Content-Encoding: nonce\0"), 12);
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        byte[] body = aes.doFinal(concat(plaintext, new byte[] {2})); // 2는 마지막 레코드라는 표시
        return ByteBuffer.allocate(86 + body.length).put(salt).putInt(RECORD_SIZE).put((byte) sender.length).put(sender).put(body).array();
    }

    /** RFC 5869. 필요한 길이가 모두 32바이트 이하라 한 번만 늘린다. */
    static byte[] hkdf(byte[] salt, byte[] secret, byte[] info, int length) throws GeneralSecurityException {
        return Arrays.copyOf(hmac(hmac(salt, secret), concat(info, new byte[] {1})), length);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }

    private static byte[] concat(byte[]... parts) {
        ByteBuffer b = ByteBuffer.allocate(Arrays.stream(parts).mapToInt(p -> p.length).sum());
        for (byte[] p : parts) b.put(p);
        return b.array();
    }
}
