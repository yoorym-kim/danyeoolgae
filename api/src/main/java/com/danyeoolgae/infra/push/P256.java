package com.danyeoolgae.infra.push;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

/** Web Push가 쓰는 P-256 키와 바이트(압축하지 않은 점 65바이트, 비밀 값 32바이트) 사이의 변환. */
final class P256 {
    static final ECParameterSpec CURVE = curve();

    private P256() {}

    /** 곡선 위의 점이 아니면 IllegalArgumentException. 엉뚱한 점으로 비밀 값을 만들지 않게 한다. */
    static ECPublicKey publicKey(byte[] raw) {
        if (raw.length != 65 || raw[0] != 4) throw new IllegalArgumentException("P-256 공개 키가 아닙니다.");
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)), y = new BigInteger(1, Arrays.copyOfRange(raw, 33, 65));
        BigInteger p = ((ECFieldFp) CURVE.getCurve().getField()).getP();
        BigInteger right = x.pow(3).add(CURVE.getCurve().getA().multiply(x)).add(CURVE.getCurve().getB()).mod(p);
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0 || !y.pow(2).mod(p).equals(right)) throw new IllegalArgumentException("P-256 공개 키가 아닙니다.");
        try {
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), CURVE));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("P-256 공개 키가 아닙니다.", e);
        }
    }

    static ECPrivateKey privateKey(byte[] raw) {
        BigInteger s = new BigInteger(1, raw);
        if (raw.length != 32 || s.signum() == 0 || s.compareTo(CURVE.getOrder()) >= 0) throw new IllegalArgumentException("P-256 비밀 키가 아닙니다.");
        try {
            return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(s, CURVE));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("P-256 비밀 키가 아닙니다.", e);
        }
    }

    static byte[] raw(ECPublicKey key) {
        byte[] out = new byte[65];
        out[0] = 4;
        put(key.getW().getAffineX(), out, 1);
        put(key.getW().getAffineY(), out, 33);
        return out;
    }

    /** 앞의 0을 채워 32바이트로 쓴다. */
    private static void put(BigInteger n, byte[] out, int at) {
        byte[] b = n.toByteArray();
        int from = Math.max(0, b.length - 32), length = b.length - from;
        System.arraycopy(b, from, out, at + 32 - length, length);
    }

    private static ECParameterSpec curve() {
        try {
            AlgorithmParameters p = AlgorithmParameters.getInstance("EC");
            p.init(new ECGenParameterSpec("secp256r1"));
            return p.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
