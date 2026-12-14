package ao.co.ensa.investor.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.CipherOutputStream;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Encryption at rest of the database backups (AES-256-GCM), with the key from AES_SECRET_KEY.
 *
 * File layout of an encrypted backup: "ENSAENC1" (8 bytes) + IV (12 bytes) + AES-GCM(gzip stream) + tag.
 * The file name is unchanged (backup_*.dump.gz), so the admin panel's list / restore / delete work as before.
 *
 * - Backups written before encryption existed (plain gzip) are still restored: they are recognised by the
 *   missing "ENSAENC1" header.
 * - When no real key is configured (unset or the public placeholder from application.yml), backups are written
 *   unencrypted, exactly as before, and a warning is logged. Backups never stop because of encryption.
 * - Changing AES_SECRET_KEY: put the old key in AES_PREVIOUS_KEYS (comma-separated) so older backups can still
 *   be restored.
 */
@Slf4j
@Component
public class BackupCrypto {

    private static final byte[] MAGIC = "ENSAENC1".getBytes(StandardCharsets.US_ASCII);
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    /** The placeholder in application.yml is public: never treat it as a secret key. */
    private static final String PLACEHOLDER_KEY = "0123456789abcdef0123456789abcdef";

    private final byte[] currentKey;
    private final List<byte[]> allKeys = new ArrayList<>();
    private final SecureRandom random = new SecureRandom();

    public BackupCrypto(@Value("${app.encryption.key:}") String key,
                        @Value("${app.encryption.previous-keys:${AES_PREVIOUS_KEYS:}}") String previousKeys) {
        this.currentKey = usable(key) ? deriveKey(key) : null;
        if (currentKey != null) allKeys.add(currentKey);
        if (previousKeys != null) {
            Arrays.stream(previousKeys.split(",")).map(String::trim).filter(BackupCrypto::usable)
                .map(BackupCrypto::deriveKey).forEach(allKeys::add);
        }
        if (currentKey == null) {
            log.warn("[Backup] AES_SECRET_KEY not set (or placeholder): backups are written WITHOUT encryption");
        }
    }

    public boolean isEnabled() {
        return currentKey != null;
    }

    /** Wraps the file stream: encrypting when a key is configured, unchanged otherwise. */
    public OutputStream wrapOutput(OutputStream out) throws IOException {
        if (currentKey == null) return out;
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(currentKey, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            out.write(MAGIC);
            out.write(iv);
            return new CipherOutputStream(out, cipher);
        } catch (GeneralSecurityException e) {
            throw new IOException("Backup encryption could not start: " + e.getMessage(), e);
        }
    }

    /** Opens a backup for reading: decrypts an encrypted one, returns a plain one as it is. */
    public InputStream openInput(Path file) throws IOException {
        byte[] head = new byte[MAGIC.length];
        int n;
        try (InputStream in = Files.newInputStream(file)) {
            n = in.readNBytes(head, 0, head.length);
        }
        if (n < MAGIC.length || !Arrays.equals(head, MAGIC)) {
            return Files.newInputStream(file);   // backup written before encryption (plain gzip)
        }
        if (allKeys.isEmpty()) {
            throw new IOException("This backup is encrypted but no AES_SECRET_KEY is configured.");
        }
        byte[] all = Files.readAllBytes(file);
        byte[] iv = Arrays.copyOfRange(all, MAGIC.length, MAGIC.length + IV_LENGTH);
        int off = MAGIC.length + IV_LENGTH;
        for (byte[] key : allKeys) {
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
                return new ByteArrayInputStream(cipher.doFinal(all, off, all.length - off));
            } catch (GeneralSecurityException e) {
                // wrong key (or damaged file): try the next key
            }
        }
        throw new IOException("This backup cannot be decrypted with the configured key(s) (AES_SECRET_KEY / AES_PREVIOUS_KEYS).");
    }

    private static boolean usable(String key) {
        return key != null && !key.isBlank() && !PLACEHOLDER_KEY.equals(key.trim());
    }

    /** A 32-byte key is used as it is (AES-256); any other length is turned into 32 bytes with SHA-256. */
    private static byte[] deriveKey(String key) {
        byte[] raw = key.trim().getBytes(StandardCharsets.UTF_8);
        if (raw.length == 32) return raw;
        try {
            return MessageDigest.getInstance("SHA-256").digest(raw);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
