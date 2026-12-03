package com.chatsystem.user;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

final class GroupCrypto {
    private static final int SALT_BYTES = 16;
    private static final int NONCE_BYTES = 12;
    private static final int FORMAT = 1;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final OAEPParameterSpec OAEP = new OAEPParameterSpec("SHA-256", "MGF1",
            MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);

    record Sealed(byte[] nonce, byte[] ciphertext) {}

    private final RSAPrivateCrtKey privateKey;
    private final String publicKey;

    private GroupCrypto(PrivateKey key) throws GeneralSecurityException {
        privateKey = (RSAPrivateCrtKey) key;
        var spec = new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent());
        publicKey = Base64.getEncoder().encodeToString(KeyFactory.getInstance("RSA").generatePublic(spec).getEncoded());
    }

    static synchronized GroupCrypto load(String endpoint, String username, char[] password)
            throws IOException, GeneralSecurityException {
        String configured = System.getProperty("chatsystem.client.keyDir", System.getenv("CHAT_CLIENT_KEY_DIR"));
        Path directory = configured == null || configured.isBlank()
                ? Path.of(System.getProperty("user.home"), ".chatsystem", "keys") : Path.of(configured);
        Files.createDirectories(directory);
        byte[] owner = (endpoint + "\n" + username).getBytes(StandardCharsets.UTF_8);
        String name = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(owner));
        Path target = directory.resolve(name + ".key");
        Path lock = directory.resolve(name + ".lock");
        try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var ignored = channel.lock()) {
            if (Files.exists(target)) {
                byte[] file = Files.readAllBytes(target);
                if (file.length < 1 + SALT_BYTES + NONCE_BYTES + 16 || file[0] != FORMAT) {
                    throw new IOException("Định dạng tệp khóa không hợp lệ.");
                }
                ByteBuffer buffer = ByteBuffer.wrap(file, 1, file.length - 1);
                byte[] salt = new byte[SALT_BYTES];
                byte[] nonce = new byte[NONCE_BYTES];
                buffer.get(salt).get(nonce);
                byte[] encrypted = new byte[buffer.remaining()];
                buffer.get(encrypted);
                byte[] der = aes(Cipher.DECRYPT_MODE, localKey(password, salt), nonce, owner).doFinal(encrypted);
                try {
                    return new GroupCrypto(KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der)));
                } finally {
                    Arrays.fill(der, (byte) 0);
                }
            }

            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(3072);
            PrivateKey key = generator.generateKeyPair().getPrivate();
            byte[] salt = randomBytes(SALT_BYTES);
            byte[] nonce = randomBytes(NONCE_BYTES);
            byte[] der = key.getEncoded();
            byte[] encrypted;
            try {
                encrypted = aes(Cipher.ENCRYPT_MODE, localKey(password, salt), nonce, owner).doFinal(der);
            } finally {
                Arrays.fill(der, (byte) 0);
            }
            byte[] file = ByteBuffer.allocate(1 + SALT_BYTES + NONCE_BYTES + encrypted.length)
                    .put((byte) FORMAT).put(salt).put(nonce).put(encrypted).array();
            Path temp = Files.createTempFile(directory, name, ".tmp");
            try {
                Files.write(temp, file);
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
            return new GroupCrypto(key);
        }
    }

    String publicKey() {
        return publicKey;
    }

    static SecretKey newGroupKey() throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return generator.generateKey();
    }

    static byte[] wrap(SecretKey key, String encodedPublicKey) throws GeneralSecurityException {
        var spec = new X509EncodedKeySpec(Base64.getDecoder().decode(encodedPublicKey));
        var publicKey = KeyFactory.getInstance("RSA").generatePublic(spec);
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.WRAP_MODE, publicKey, OAEP);
        return cipher.wrap(key);
    }

    SecretKey unwrap(byte[] envelope) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.UNWRAP_MODE, privateKey, OAEP);
        return (SecretKey) cipher.unwrap(envelope, "AES", Cipher.SECRET_KEY);
    }

    static Sealed seal(SecretKey key, long group, int version, long sender, String message) throws GeneralSecurityException {
        byte[] nonce = randomBytes(NONCE_BYTES);
        byte[] ciphertext = aes(Cipher.ENCRYPT_MODE, key, nonce, groupContext(group, version, sender))
                .doFinal(message.getBytes(StandardCharsets.UTF_8));
        return new Sealed(nonce, ciphertext);
    }

    static String open(SecretKey key, long group, int version, long sender, byte[] nonce, byte[] ciphertext)
            throws GeneralSecurityException {
        byte[] plaintext = aes(Cipher.DECRYPT_MODE, key, nonce, groupContext(group, version, sender)).doFinal(ciphertext);
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    private static byte[] groupContext(long group, int version, long sender) {
        return ByteBuffer.allocate(20).putLong(group).putInt(version).putLong(sender).array();
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static SecretKey localKey(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 310_000, 256);
        try {
            byte[] bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try {
                return new SecretKeySpec(bytes, "AES");
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } finally {
            spec.clearPassword();
        }
    }

    private static Cipher aes(int mode, SecretKey key, byte[] nonce, byte[] aad) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(aad);
        return cipher;
    }
}
