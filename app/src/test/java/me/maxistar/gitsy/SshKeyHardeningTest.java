package me.maxistar.gitsy;

import com.google.gson.Gson;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class SshKeyHardeningTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    static final SshSecretCipher CIPHER = new SshSecretCipher() {
        public String encrypt(byte[] value, String aad) { return aad + ":" + Base64.getEncoder().encodeToString(value); }
        public byte[] decrypt(String value, String aad) throws Exception {
            if (!value.startsWith(aad + ":")) throw new IOException("unreadable ciphertext");
            return Base64.getDecoder().decode(value.substring(aad.length() + 1));
        }
    };
    private SshIdentityMetadata metadata(String id) { return new SshIdentityMetadata("RSA", 3072, id, false); }
    private byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private SshIdentityImporter importer(File root) {
        return new SshIdentityImporter(new SshPrivateKeyParser(),
                new EncryptedFileSshIdentityRepository(root, CIPHER, new Gson()),
                new EncryptedFileSshPassphraseRepository(new File(root, "passphrase.enc"), CIPHER));
    }

    @Test public void generatorStoresMatchingPublicKeyForBothAlgorithms() throws Exception {
        for (int type : new int[]{KeyPair.ED25519, KeyPair.RSA}) {
            File root = temporary.newFolder();
            SshPrivateKeyGenerator.GeneratedKey generated = new SshPrivateKeyGenerator(
                    new SshPrivateKeyParser(), importer(root)).generateAndStore(type);
            SshIdentityStore store = new SshIdentityStore(root, CIPHER);
            byte[] secret = store.key();
            KeyPair pair = KeyPair.load(new JSch(), secret, null);
            try {
                ByteArrayOutputStream publicKey = new ByteArrayOutputStream();
                pair.writePublicKey(publicKey, "gitsy@android");
                assertEquals(publicKey.toString("UTF-8").trim(), generated.getPublicKey());
                assertEquals(type == KeyPair.RSA ? 3072 : 256, generated.getMetadata().getKeySize());
                assertFalse(store.hasPassphrase());
                assertFalse(generated.getPublicKey().contains("PRIVATE"));
            } finally { pair.dispose(); Arrays.fill(secret, (byte) 0); }
        }
    }

    @Test public void everyInterruptedCommitRecoversWholeOldOrNewSnapshot() throws Exception {
        for (String boundary : new String[]{"before-write", "staged", "before-commit", "committed", "cleaned"}) {
            for (boolean replacing : new boolean[]{false, true}) {
                File root = temporary.newFolder();
                SshIdentityStore initial = new SshIdentityStore(root, CIPHER);
                if (replacing) initial.replace(metadata("old"), bytes("old"), bytes("old-pass"), false);
                SshIdentityStore interrupted = new SshIdentityStore(root, CIPHER, point -> {
                    if (point.equals(boundary)) throw new SimulatedProcessDeath();
                });
                try { interrupted.replace(metadata("new"), bytes("new"), null, false); fail(); }
                catch (SimulatedProcessDeath expected) { }
                SshIdentityStore restarted = new SshIdentityStore(root, CIPHER);
                boolean committed = boundary.equals("committed") || boundary.equals("cleaned");
                assertEquals(replacing || committed, restarted.exists());
                if (committed) {
                    assertArrayEquals(bytes("new"), restarted.key());
                    assertFalse(restarted.hasPassphrase());
                } else if (replacing) {
                    assertArrayEquals(bytes("old"), restarted.key());
                    assertArrayEquals(bytes("old-pass"), restarted.passphrase());
                }
            }
        }
    }

    @Test public void cleanupFailureDoesNotReportRollbackAndDeleteCannotResurrectLegacyKey() throws Exception {
        File root = temporary.newFolder();
        legacy(root, "active", "old");
        SshIdentityStore store = new SshIdentityStore(root, CIPHER, point -> {
            if (point.equals("committed")) throw new IOException("cleanup");
        });
        store.replace(metadata("new"), bytes("new"), null, false);
        assertArrayEquals(bytes("new"), new SshIdentityStore(root, CIPHER).key());
        store.delete();
        assertFalse(new SshIdentityStore(root, CIPHER).exists());
    }

    @Test public void unreadableOldIdentityRequiresExplicitRecoveryAndFailureKeepsBytes() throws Exception {
        File root = temporary.newFolder();
        SshIdentityStore store = new SshIdentityStore(root, CIPHER);
        store.replace(metadata("old"), bytes("old"), null, false);
        File committed = new File(root, "identity-v2.json");
        Files.write(committed.toPath(), bytes("broken restored ciphertext"));
        byte[] before = Files.readAllBytes(committed.toPath());
        SshPrivateKeyGenerator generator = new SshPrivateKeyGenerator(new SshPrivateKeyParser(), importer(root));
        try { generator.generateAndStore(KeyPair.ED25519); fail(); }
        catch (Exception expected) { }
        assertArrayEquals(before, Files.readAllBytes(committed.toPath()));
        SshIdentityStore failed = new SshIdentityStore(root, CIPHER, point -> {
            if (point.equals("before-commit")) throw new IOException("storage");
        });
        try { failed.replace(metadata("new"), bytes("new"), null, true); fail(); }
        catch (IOException expected) { }
        assertArrayEquals(before, Files.readAllBytes(committed.toPath()));
        generator.generateAndStore(KeyPair.ED25519, true);
        assertEquals("Ed25519", store.metadata().getAlgorithm());
    }

    @Test public void legacyBackupRecoversButAmbiguousOrStagedKeysAreNotSelected() throws Exception {
        File root = temporary.newFolder();
        legacy(root, ".backup-1", "old");
        legacy(root, ".staging-2", "uncommitted");
        assertArrayEquals(bytes("old"), new SshIdentityStore(root, CIPHER).key());
        File ambiguous = temporary.newFolder();
        legacy(ambiguous, ".backup-1", "first"); legacy(ambiguous, ".backup-2", "second");
        try { new SshIdentityStore(ambiguous, CIPHER).key(); fail(); }
        catch (IOException expected) { }
        assertTrue(new File(ambiguous, ".backup-1").exists());
        File staged = temporary.newFolder(); legacy(staged, ".staging-1", "uncommitted");
        assertFalse(new SshIdentityStore(staged, CIPHER).exists());
    }

    @Test public void pendingOperationRejectsMutationAndDeliversResultToReplacementObserver() throws Exception {
        SshKeyOperation operation = new SshKeyOperation();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), delivered = new CountDownLatch(1);
        Runnable oldScreen = () -> {};
        operation.observe(oldScreen);
        assertTrue(operation.start(() -> { entered.countDown(); release.await(5, TimeUnit.SECONDS); return null; }));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        operation.remove(oldScreen);
        operation.observe(() -> { if (!operation.isRunning()) delivered.countDown(); });
        try {
            assertFalse(operation.start(() -> null));
            try { operation.mutate(() -> { fail("concurrent mutation"); return null; }); fail(); }
            catch (IllegalStateException expected) { }
        } finally { release.countDown(); }
        assertTrue(delivered.await(5, TimeUnit.SECONDS));
        assertTrue(operation.consumeResult()); assertFalse(operation.consumeResult());
        assertFalse(operation.failed());
        assertFalse(new SshKeyOperation().isRunning());
    }

    @Test public void unsupportedTypeAndStorageFailureKeepConfiguredIdentity() throws Exception {
        File root = temporary.newFolder();
        SshPrivateKeyGenerator generator = new SshPrivateKeyGenerator(new SshPrivateKeyParser(), importer(root));
        generator.generateAndStore(KeyPair.ED25519);
        byte[] before = Files.readAllBytes(new File(root, "identity-v2.json").toPath());
        try { generator.generateAndStore(KeyPair.DSA); fail(); }
        catch (IllegalArgumentException expected) { }
        SshIdentityStore failingStore = new SshIdentityStore(root, CIPHER, point -> {
            if (point.equals("staged")) throw new IOException("storage failure");
        });
        SshIdentityImporter failingImporter = new SshIdentityImporter(new SshPrivateKeyParser(),
                new EncryptedFileSshIdentityRepository(failingStore),
                new EncryptedFileSshPassphraseRepository(new File(root, "passphrase.enc"), CIPHER));
        try { new SshPrivateKeyGenerator(new SshPrivateKeyParser(), failingImporter)
                .generateAndStore(KeyPair.RSA); fail(); }
        catch (IOException expected) { }
        assertArrayEquals(before, Files.readAllBytes(new File(root, "identity-v2.json").toPath()));
    }

    @Test public void migrationInterruptionKeepsLegacyIdentityUntilCommit() throws Exception {
        for (String boundary : new String[]{"before-write", "staged", "before-commit", "committed", "cleaned"}) {
            File root = temporary.newFolder();
            legacy(root, "active", "old");
            Files.write(new File(root, "passphrase.enc").toPath(),
                    bytes(CIPHER.encrypt(bytes("old-pass"), "gitsy:ssh-passphrase:global")));
            SshIdentityStore interrupted = new SshIdentityStore(root, CIPHER, point -> {
                if (point.equals(boundary)) throw new SimulatedProcessDeath();
            });
            try { interrupted.replace(metadata("new"), bytes("new"), null, false); fail(); }
            catch (SimulatedProcessDeath expected) { }
            SshIdentityStore restarted = new SshIdentityStore(root, CIPHER);
            boolean committed = boundary.equals("committed") || boundary.equals("cleaned");
            assertArrayEquals(bytes(committed ? "new" : "old"), restarted.key());
            assertEquals(!committed, restarted.hasPassphrase());
        }
    }

    @Test public void readerWaitsForCommitAndReceivesMatchingIdentityAndPassphrase() throws Exception {
        File root = temporary.newFolder();
        SshIdentityStore store = new SshIdentityStore(root, CIPHER);
        store.replace(metadata("old"), bytes("old"), bytes("old-pass"), false);
        CountDownLatch staged = new CountDownLatch(1), release = new CountDownLatch(1);
        SshIdentityStore blocked = new SshIdentityStore(root, CIPHER, point -> {
            if (point.equals("before-commit")) {
                staged.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("timeout");
            }
        });
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<?> writer = executor.submit(() -> {
                try { blocked.replace(metadata("new"), bytes("new"), bytes("new-pass"), false); }
                catch (Exception error) { throw new RuntimeException(error); }
            });
            assertTrue(staged.await(5, TimeUnit.SECONDS));
            SshIdentityMaterialLoader loader = new SshIdentityMaterialLoader(
                    new EncryptedFileSshIdentityRepository(root, CIPHER, new Gson()),
                    new EncryptedFileSshPassphraseRepository(new File(root, "passphrase.enc"), CIPHER));
            java.util.concurrent.Future<SshIdentityMaterial> reader = executor.submit(loader::load);
            try { reader.get(100, TimeUnit.MILLISECONDS); fail("read crossed incomplete commit"); }
            catch (java.util.concurrent.TimeoutException expected) { }
            release.countDown(); writer.get(5, TimeUnit.SECONDS);
            try (SshIdentityMaterial material = reader.get(5, TimeUnit.SECONDS)) {
                assertArrayEquals(bytes("new"), material.getPrivateKey());
                assertArrayEquals(bytes("new-pass"), material.getPassphrase());
            }
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    @Test public void unavailableKeyOrPassphraseNeedsExplicitRecovery() throws Exception {
        for (String field : new String[]{"key", "passphrase", "metadata"}) {
            File root = temporary.newFolder();
            SshIdentityStore store = new SshIdentityStore(root, CIPHER);
            store.replace(metadata("old"), bytes("old"), bytes("old-pass"), false);
            File file = new File(root, "identity-v2.json");
            com.google.gson.JsonObject envelope = new Gson().fromJson(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8), com.google.gson.JsonObject.class);
            if (field.equals("metadata")) envelope.add("metadata", new com.google.gson.JsonObject());
            else envelope.addProperty(field, "ciphertext-from-unavailable-keystore");
            Files.write(file.toPath(), bytes(envelope.toString()));
            byte[] before = Files.readAllBytes(file.toPath());
            try { store.replace(metadata("new"), bytes("new"), null, false); fail(); }
            catch (Exception expected) { }
            assertArrayEquals(before, Files.readAllBytes(file.toPath()));
            store.replace(metadata("new"), bytes("new"), null, true);
            assertArrayEquals(bytes("new"), store.key());
            assertFalse(store.hasPassphrase());
        }
    }

    @Test public void operationFailureIsReportedWithoutChangingStoredIdentity() throws Exception {
        File root = temporary.newFolder();
        SshIdentityStore store = new SshIdentityStore(root, CIPHER);
        store.replace(metadata("old"), bytes("old"), null, false);
        SshKeyOperation operation = new SshKeyOperation();
        CountDownLatch done = new CountDownLatch(1);
        operation.observe(() -> { if (!operation.isRunning()) done.countDown(); });
        assertTrue(operation.start(() -> { throw new IOException("generation failure"); }));
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(operation.failed()); assertTrue(operation.consumeResult());
        assertArrayEquals(bytes("old"), store.key());
    }

    @Test public void everyBackupModeExcludesWholeSshDirectoryOnly() throws Exception {
        javax.xml.parsers.DocumentBuilder parser = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder();
        File resources = new File("src/main/res/xml");
        org.w3c.dom.Document legacy = parser.parse(new File(resources, "backup_rules.xml"));
        assertExclusion(legacy.getDocumentElement());
        org.w3c.dom.Document modern = parser.parse(new File(resources, "data_extraction_rules.xml"));
        assertExclusion((org.w3c.dom.Element) modern.getElementsByTagName("cloud-backup").item(0));
        assertExclusion((org.w3c.dom.Element) modern.getElementsByTagName("device-transfer").item(0));
    }

    private void assertExclusion(org.w3c.dom.Element section) {
        org.w3c.dom.NodeList exclusions = section.getElementsByTagName("exclude");
        assertEquals(1, exclusions.getLength());
        org.w3c.dom.Element exclusion = (org.w3c.dom.Element) exclusions.item(0);
        assertEquals("file", exclusion.getAttribute("domain"));
        assertEquals("ssh-identity/", exclusion.getAttribute("path"));
        assertEquals(0, section.getElementsByTagName("include").getLength());
    }

    private void legacy(File root, String name, String value) throws Exception {
        File dir = new File(root, name); assertTrue(dir.mkdir());
        Files.write(new File(dir, "metadata.json").toPath(), bytes(new Gson().toJson(metadata(value))));
        Files.write(new File(dir, "private-key.enc").toPath(), bytes(CIPHER.encrypt(bytes(value), "gitsy:ssh-private-key:global")));
    }
    private static class SimulatedProcessDeath extends Error { }
}
