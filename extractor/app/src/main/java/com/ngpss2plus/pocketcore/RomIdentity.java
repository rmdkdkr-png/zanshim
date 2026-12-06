package com.ngpss2plus.pocketcore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reviewed original ROM identities, independent of filenames and archive containers.
 * Source: (a tool not in this bundle) at 620fa0379570b2a40333d9bb7cdaaccbbcb7db41.
 * This is the existing release allowlist, not a claim of independent dump certification.
 * League.ROMS includes modified/patch outputs and must NEVER populate this list.
 */
public final class RomIdentity {
    public static final int MAX_ROM = 8 * 1024 * 1024;
    private static final Map<String, String> ORIGINALS = new LinkedHashMap<>();
    static {
        add("svc", "dfea3ad9af4a631de6f97d86589b971e");
        add("ss2", "8d6a36acd3b171970d87d2fca6796a4a");
        add("ss1", "d13f954b2f1c703bdf857837c24e332e");
        add("lb", "83fa4cb3c629aa57c12f9cec52c5a53d");
        add("kofr2", "d5c583a11012494c2ed738b2a2c5ab53");
        add("ffc", "690a3397f20e31b2c4a2833f51670245");
        add("ms1", "a7dfee9950d0679cabb4ee6dfc530fb6", "4d3efef436c67d4f4e031951b97d64c8");
        add("ms2", "a58f7c41cd9e6c96cd5b4b477f022570");
        add("cfc1", "74e8381e94565e21a3197449bb4423bf", "3bcc1c9ef59a75e3c2e6b49be6b84bab");
        add("cfc2", "ebc0e8c33d1a5e5be5457ad988233feb");
    }
    private static void add(String game, String... hashes) {
        for (String hash : hashes) ORIGINALS.put(hash, game);
    }
    static Map<String, String> originals() { return new LinkedHashMap<>(ORIGINALS); }
    public static String gameForMd5(String hash) { return ORIGINALS.get(hash); }
    public static String originalGame(byte[] bytes) {
        return bytes == null || bytes.length == 0 || bytes.length > MAX_ROM ? null : gameForMd5(md5(bytes));
    }
    public static String originalGame(File file) {
        try { return originalGame(read(file)); } catch (IOException e) { return null; }
    }
    public static String md5(byte[] bytes) { return digest("MD5", bytes); }
    public static String sha256(byte[] bytes) { return digest("SHA-256", bytes); }
    private static String digest(String algorithm, byte[] bytes) {
        if (bytes == null) return "";
        try {
            StringBuilder out = new StringBuilder();
            for (byte b : MessageDigest.getInstance(algorithm).digest(bytes))
                out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (Exception e) { return ""; }
    }
    public static byte[] read(File file) throws IOException {
        if (file == null || !file.isFile() || file.length() <= 0 || file.length() > MAX_ROM)
            throw new IOException("ROM size or file unavailable");
        try (InputStream in = new FileInputStream(file)) { return read(in); }
    }
    public static byte[] read(InputStream in) throws IOException {
        if (in == null) throw new IOException("ROM stream unavailable");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int count; (count = in.read(buf)) != -1;) {
            if (count == 0) throw new IOException("ROM read stalled");
            if (out.size() + count > MAX_ROM) throw new IOException("ROM too large");
            out.write(buf, 0, count);
        }
        if (out.size() == 0) throw new IOException("ROM empty");
        return out.toByteArray();
    }

    /** Already verified bytes only. Never replace an existing ROM (including same-size data).
     * Returning null means an identical copy already exists under this basename/numbered name.
     * The temporary file is on the destination volume; no incomplete ROM becomes launchable.
     */
    static synchronized File storeOriginal(byte[] bytes, File directory, String name) throws IOException {
        if (originalGame(bytes) == null) throw new IOException("Unverified original ROM");
        return storeBytes(bytes, directory, name);
    }
    static synchronized File storeBytes(byte[] bytes, File directory, String name) throws IOException {
        String clean = name == null ? "" : name.replace('\\', '/');
        clean = clean.substring(clean.lastIndexOf('/') + 1);
        if (clean.isEmpty() || clean.equals(".") || clean.equals("..")) throw new IOException("ROM name missing");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("ROM directory unavailable");
        int dot = clean.lastIndexOf('.');
        String base = dot > 0 ? clean.substring(0, dot) : clean;
        String ext = dot > 0 ? clean.substring(dot) : "";
        String hash = sha256(bytes);
        File target;
        int number = 1;
        for (;;) {
            target = new File(directory, number == 1 ? clean : base + " (" + number + ")" + ext);
            if (!target.exists()) break;
            try { if (hash.equals(sha256(read(target)))) return null; } catch (IOException ignored) { }
            number++;
        }
        File tmp = File.createTempFile(".rom-import-", ".part", directory);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(bytes); out.getFD().sync(); }
            // No REPLACE_EXISTING: another import/file manager must not be overwritten.
            java.nio.file.Files.move(tmp.toPath(), target.toPath());
            return target;
        } finally { tmp.delete(); }
    }
    private RomIdentity() { }
}
