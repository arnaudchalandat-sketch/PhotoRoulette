package org.francestudent.photoroulette;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end encryption. The creator draws a game key, handed to each player through an ECDH exchange.
 * Each photo has its own key, itself encrypted with the game key.
 */
final class Crypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int IV_BYTES = 12;

    private Crypto() {
    }

    static byte[] random(int bytes) {
        byte[] result = new byte[bytes];
        RANDOM.nextBytes(result);
        return result;
    }

    static String newCode() {
        String letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 6; i++) code.append(letters.charAt(RANDOM.nextInt(letters.length())));
        return code.toString();
    }

    static KeyPair newPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    /** Same result on both sides: my private key with your public key, or the opposite. */
    static byte[] sharedKey(String myPrivate, String otherPublic) throws Exception {
        KeyFactory factory = KeyFactory.getInstance("EC");
        PrivateKey mine = factory.generatePrivate(new PKCS8EncodedKeySpec(decode(myPrivate)));
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(mine);
        agreement.doPhase(factory.generatePublic(new X509EncodedKeySpec(decode(otherPublic))), true);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update("photoroulette game key".getBytes(StandardCharsets.UTF_8));
        return digest.digest(agreement.generateSecret());
    }

    /** Random IV, then AES-256-GCM. */
    static byte[] encrypt(byte[] key, byte[] data) throws Exception {
        byte[] iv = random(IV_BYTES);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] result = new byte[IV_BYTES + cipher.getOutputSize(data.length)];
        System.arraycopy(iv, 0, result, 0, IV_BYTES);
        cipher.doFinal(data, 0, data.length, result, IV_BYTES);
        return result;
    }

    static byte[] decrypt(byte[] key, byte[] data) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, data, 0, IV_BYTES));
        return cipher.doFinal(data, IV_BYTES, data.length - IV_BYTES);
    }

    static String encode(byte[] data) {
        return Base64.encodeToString(data, Base64.NO_WRAP);
    }

    static byte[] decode(String text) {
        return Base64.decode(text, Base64.NO_WRAP);
    }

    static String sha256(String text) throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))) {
            hex.append(String.format("%02x", b & 0xFF));
        }
        return hex.toString();
    }
}
