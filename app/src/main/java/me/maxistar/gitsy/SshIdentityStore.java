package me.maxistar.gitsy;

import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** One atomic ciphertext envelope; all instances share a snapshot/commit lock. */
final class SshIdentityStore {
    static final Object LOCK = new Object();
    private static final String KEY_AAD = "gitsy:ssh-private-key:global";
    private static final String PASS_AAD = "gitsy:ssh-passphrase:global";
    final File root;
    private final SshSecretCipher cipher;
    private final Gson gson = new Gson();
    interface Faults { void at(String point) throws Exception; }
    private final Faults faults;
    SshIdentityStore(File root, SshSecretCipher cipher) { this(root, cipher, point -> {}); }
    SshIdentityStore(File root, SshSecretCipher cipher, Faults faults) {
        this.root = root; this.cipher = cipher; this.faults = faults;
    }
    private File committed() { return new File(root, "identity-v2.json"); }
    private static final class Envelope {
        int version = 2;
        SshIdentityMetadata metadata;
        String key;
        String passphrase;
    }
    boolean exists() {
        synchronized (LOCK) {
            try { return read().metadata != null; }
            catch (Exception error) { return hasArtifacts(); }
        }
    }
    boolean hasArtifacts() {
        File[] files = root.listFiles((dir, name) -> !name.equals("identity-v2.next"));
        return files != null && files.length > 0;
    }
    SshIdentityMetadata metadata() throws Exception {
        synchronized (LOCK) { return required().metadata; }
    }
    byte[] key() throws Exception {
        synchronized (LOCK) { return cipher.decrypt(required().key, KEY_AAD); }
    }
    boolean hasPassphrase() {
        synchronized (LOCK) {
            try { return read().passphrase != null; }
            catch (Exception error) { return new File(root, "passphrase.enc").exists(); }
        }
    }
    byte[] passphrase() throws Exception {
        synchronized (LOCK) {
            String value = required().passphrase;
            if (value == null) throw new IOException("SSH passphrase missing");
            return cipher.decrypt(value, PASS_AAD);
        }
    }
    void replace(SshIdentityMetadata metadata, byte[] key, byte[] pass, boolean recovery)
            throws Exception {
        synchronized (LOCK) {
            if (!recovery) verifyReadable();
            Envelope next = new Envelope();
            next.metadata = metadata;
            next.key = cipher.encrypt(key, KEY_AAD);
            next.passphrase = pass == null ? null : cipher.encrypt(pass, PASS_AAD);
            commit(next);
        }
    }
    void verifyReadable() throws Exception {
        synchronized (LOCK) { verifySnapshotReadable(); }
    }
    private void verifySnapshotReadable() throws Exception {
        Envelope current = read();
        byte[] key = null, pass = null;
        try {
            if (current.metadata != null) key = cipher.decrypt(current.key, KEY_AAD);
            if (current.passphrase != null) pass = cipher.decrypt(current.passphrase, PASS_AAD);
        } finally {
            if (key != null) Arrays.fill(key, (byte) 0);
            if (pass != null) Arrays.fill(pass, (byte) 0);
        }
    }
    void saveIdentity(SshIdentityMetadata metadata, byte[] key) throws Exception {
        synchronized (LOCK) {
            Envelope next = read();
            next.metadata = metadata; next.key = cipher.encrypt(key, KEY_AAD);
            commit(next);
        }
    }
    void savePassphrase(byte[] pass) throws Exception {
        synchronized (LOCK) {
            Envelope next = required();
            next.passphrase = pass == null ? null : cipher.encrypt(pass, PASS_AAD);
            commit(next);
        }
    }
    void delete() throws Exception {
        synchronized (LOCK) { commit(new Envelope()); }
    }
    private Envelope required() throws Exception {
        Envelope value = read();
        if (value.metadata == null) throw new IOException("SSH identity missing");
        return value;
    }
    private Envelope read() throws Exception {
        if (committed().isFile()) {
            Envelope value = gson.fromJson(text(committed()), Envelope.class);
            if (value == null || value.version != 2 ||
                    (value.metadata == null) != (value.key == null) ||
                    (value.metadata == null && value.passphrase != null))
                throw new IOException("SSH identity is corrupt");
            if (value.metadata != null && (value.metadata.getAlgorithm() == null ||
                    value.metadata.getFingerprint() == null)) throw new IOException("SSH metadata is corrupt");
            return value;
        }
        File active = new File(root, "active");
        if (!active.exists()) {
            File[] backups = root.listFiles((dir, name) -> name.startsWith(".backup-"));
            if (backups != null && backups.length > 0) {
                if (backups.length != 1 || !complete(backups[0]))
                    throw new IOException("SSH recovery requires confirmation");
                if (!backups[0].renameTo(active)) throw new IOException("Cannot recover SSH identity");
                syncDirectory();
            }
        }
        Envelope legacy = new Envelope();
        if (active.exists()) {
            if (!complete(active)) throw new IOException("SSH identity is incomplete");
            legacy.metadata = gson.fromJson(text(new File(active, "metadata.json")), SshIdentityMetadata.class);
            if (legacy.metadata == null || legacy.metadata.getAlgorithm() == null ||
                    legacy.metadata.getFingerprint() == null) throw new IOException("SSH metadata is corrupt");
            legacy.key = text(new File(active, "private-key.enc"));
            File pass = new File(root, "passphrase.enc");
            File[] passBackups = root.listFiles((dir, name) -> name.startsWith(".passphrase-backup-"));
            if (!pass.exists() && passBackups != null && passBackups.length > 0)
                throw new IOException("SSH passphrase recovery requires confirmation");
            if (pass.isFile()) legacy.passphrase = text(pass);
        } else if (hasArtifacts()) {
            // Uncommitted legacy staging is never adopted.
            File[] entries = root.listFiles((dir, name) -> !name.startsWith(".staging-") &&
                    !name.startsWith(".passphrase-staging-") && !name.equals("identity-v2.next"));
            if (entries != null && entries.length > 0) throw new IOException("SSH recovery requires confirmation");
        }
        return legacy;
    }
    private boolean complete(File directory) {
        return new File(directory, "metadata.json").isFile() &&
                new File(directory, "private-key.enc").isFile();
    }
    private void commit(Envelope next) throws Exception {
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot create SSH store");
        File staged = new File(root, "identity-v2.next");
        faults.at("before-write");
        try (FileOutputStream output = new FileOutputStream(staged)) {
            output.write(gson.toJson(next).getBytes(StandardCharsets.UTF_8));
            output.flush(); output.getFD().sync();
        }
        faults.at("staged");
        syncDirectory();
        faults.at("before-commit");
        // POSIX rename replaces a file atomically on Android's app-private filesystem.
        if (!staged.renameTo(committed())) throw new IOException("Cannot commit SSH identity");
        // Rename is the commit point. Cleanup/durability failures must not report rollback.
        try {
            syncDirectory();
            faults.at("committed");
            File[] legacy = root.listFiles((dir, name) -> !name.equals("identity-v2.json"));
            if (legacy != null) for (File file : legacy) remove(file);
            faults.at("cleaned");
        } catch (Exception ignored) { /* committed identity remains authoritative */ }
    }
    private void syncDirectory() throws Exception {
        if (!"Dalvik".equals(System.getProperty("java.vm.name"))) return;
        java.io.FileDescriptor descriptor = android.system.Os.open(root.getPath(),
                android.system.OsConstants.O_RDONLY, 0);
        try { android.system.Os.fsync(descriptor); }
        finally { android.system.Os.close(descriptor); }
    }
    private static String text(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
    private static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        file.delete(); // best effort after commit; never roll back the new identity
    }
}
