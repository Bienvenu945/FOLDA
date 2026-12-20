package com.folda.launcher;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Real offline AES-256-GCM encrypted vault stored in private app storage.
 * Key derived via PBKDF2WithHmacSHA256 (120,000 iterations, random 16-byte salt).
 * Each encrypted file uses a fresh random 12-byte GCM IV + 128-bit auth tag.
 */
public final class VaultEngine {
    private static final String VAULT_DIR = "folda_vault";
    private static final String SALT_FILE = "vault.salt";
    private static final String INDEX_FILE = "vault.index.enc";
    private static final int ITERATIONS = 120_000;
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    public static final class VaultEntry {
        public final String id;
        public final String name;
        public final String mimeType;
        public final long size;
        public final long addedMs;

        public VaultEntry(String id, String name, String mimeType, long size, long addedMs) {
            this.id = id;
            this.name = name;
            this.mimeType = mimeType == null ? "application/octet-stream" : mimeType;
            this.size = Math.max(0L, size);
            this.addedMs = addedMs;
        }
    }

    private final File dir;
    private final SecureRandom random = new SecureRandom();
    private byte[] keyBytes;

    public VaultEngine(Context context) {
        this.dir = new File(context.getFilesDir(), VAULT_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }

    public boolean isInitialized() {
        return new File(dir, SALT_FILE).exists() && new File(dir, INDEX_FILE).exists();
    }

    public boolean isUnlocked() {
        return keyBytes != null;
    }

    public void lock() {
        if (keyBytes != null) {
            Arrays.fill(keyBytes, (byte) 0);
            keyBytes = null;
        }
    }

    public List<VaultEntry> createOrUnlock(char[] passphrase) throws Exception {
        if (passphrase == null || passphrase.length < 4) {
            throw new IllegalArgumentException("Passphrase must be at least 4 characters");
        }
        File saltFile = new File(dir, SALT_FILE);
        File indexFile = new File(dir, INDEX_FILE);
        if (!isInitialized()) {
            byte[] salt = new byte[SALT_BYTES];
            random.nextBytes(salt);
            keyBytes = deriveKey(passphrase, salt);
            writeRaw(saltFile, salt);
            List<VaultEntry> empty = new ArrayList<>();
            saveIndex(empty);
            return empty;
        }
        byte[] salt = readRaw(saltFile);
        byte[] candidate = deriveKey(passphrase, salt);
        try {
            List<VaultEntry> entries = loadIndexWithKey(indexFile, candidate);
            keyBytes = candidate;
            return entries;
        } catch (Exception e) {
            Arrays.fill(candidate, (byte) 0);
            throw new IOException("Invalid passphrase or corrupted vault", e);
        }
    }

    public List<VaultEntry> listEntries() throws Exception {
        requireUnlocked();
        return loadIndexWithKey(new File(dir, INDEX_FILE), keyBytes);
    }

    public VaultEntry importFromUri(Context context, Uri sourceUri) throws Exception {
        requireUnlocked();
        SafFileHelper.DocEntry info = SafFileHelper.querySingleDocument(context, sourceUri);
        String name = info != null && !info.name.isEmpty() ? info.name : "file";
        String mime = info != null && !info.mimeType.isEmpty() ? info.mimeType : "application/octet-stream";
        String id = UUID.randomUUID().toString();
        File blob = new File(dir, id + ".enc");
        long written = 0L;

        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(), new GCMParameterSpec(TAG_BITS, iv));

        try (InputStream in = context.getContentResolver().openInputStream(sourceUri);
             FileOutputStream fos = new FileOutputStream(blob)) {
            if (in == null) throw new IOException("Source stream unavailable");
            fos.write(iv);
            try (CipherOutputStream cos = new CipherOutputStream(fos, cipher)) {
                byte[] buf = new byte[16 * 1024];
                int read;
                while ((read = in.read(buf)) != -1) {
                    cos.write(buf, 0, read);
                    written += read;
                }
            }
        } catch (Exception e) {
            blob.delete();
            throw e;
        }

        VaultEntry entry = new VaultEntry(id, name, mime, written, System.currentTimeMillis());
        List<VaultEntry> entries = listEntries();
        entries.add(0, entry);
        saveIndex(entries);
        return entry;
    }

    public void exportToUri(Context context, VaultEntry entry, Uri destUri) throws Exception {
        requireUnlocked();
        File blob = new File(dir, entry.id + ".enc");
        if (!blob.exists()) throw new IOException("Encrypted blob missing");
        try (FileInputStream fis = new FileInputStream(blob);
             OutputStream out = context.getContentResolver().openOutputStream(destUri)) {
            if (out == null) throw new IOException("Destination stream unavailable");
            byte[] iv = readExact(fis, IV_BYTES);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(TAG_BITS, iv));
            try (CipherInputStream cis = new CipherInputStream(fis, cipher)) {
                byte[] buf = new byte[16 * 1024];
                int read;
                while ((read = cis.read(buf)) != -1) {
                    out.write(buf, 0, read);
                }
                out.flush();
            }
        }
    }

    public void deleteEntry(VaultEntry entry) throws Exception {
        requireUnlocked();
        File blob = new File(dir, entry.id + ".enc");
        if (blob.exists()) blob.delete();
        List<VaultEntry> entries = listEntries();
        entries.removeIf(e -> e.id.equals(entry.id));
        saveIndex(entries);
    }

    private void saveIndex(List<VaultEntry> entries) throws Exception {
        JSONArray arr = new JSONArray();
        for (VaultEntry e : entries) {
            JSONObject obj = new JSONObject();
            obj.put("id", e.id);
            obj.put("name", e.name);
            obj.put("mime", e.mimeType);
            obj.put("size", e.size);
            obj.put("ts", e.addedMs);
            arr.put(obj);
        }
        byte[] plain = arr.toString().getBytes(StandardCharsets.UTF_8);
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(), new GCMParameterSpec(TAG_BITS, iv));
        byte[] encrypted = cipher.doFinal(plain);
        File indexFile = new File(dir, INDEX_FILE);
        try (FileOutputStream fos = new FileOutputStream(indexFile)) {
            fos.write(iv);
            fos.write(encrypted);
        }
    }

    private List<VaultEntry> loadIndexWithKey(File indexFile, byte[] candidateKey) throws Exception {
        byte[] all = readRaw(indexFile);
        if (all.length <= IV_BYTES) throw new IOException("Corrupted index");
        byte[] iv = Arrays.copyOfRange(all, 0, IV_BYTES);
        byte[] cipherBytes = Arrays.copyOfRange(all, IV_BYTES, all.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(candidateKey, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        byte[] plain = cipher.doFinal(cipherBytes);
        JSONArray arr = new JSONArray(new String(plain, StandardCharsets.UTF_8));
        List<VaultEntry> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            out.add(new VaultEntry(
                    o.optString("id"),
                    o.optString("name"),
                    o.optString("mime", "application/octet-stream"),
                    o.optLong("size", 0L),
                    o.optLong("ts", 0L)));
        }
        return out;
    }

    private byte[] deriveKey(char[] passphrase, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, ITERATIONS, KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return factory.generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    private SecretKey secretKey() {
        return new SecretKeySpec(keyBytes, "AES");
    }

    private void requireUnlocked() {
        if (keyBytes == null) throw new IllegalStateException("Vault is locked");
    }

    private static void writeRaw(File f, byte[] data) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
    }

    private static byte[] readRaw(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = fis.read(buf)) != -1) out.write(buf, 0, r);
            return out.toByteArray();
        }
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int offset = 0;
        while (offset < len) {
            int r = in.read(buf, offset, len - offset);
            if (r == -1) throw new IOException("Unexpected EOF");
            offset += r;
        }
        return buf;
    }
}
