package me.maxistar.gitsy;

import com.google.gson.Gson;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import org.eclipse.jgit.api.Git;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class WidgetSyncSshIntegrationTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void widgetBatchPreservesUnknownChangedAndMissingKeySecurityWhileCloningAndSyncing() throws Exception {
        File bareDir = temp.newFolder("remote"), seedDir = temp.newFolder("seed"), files = temp.newFolder("files");
        KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.ED25519);
        ByteArrayOutputStream secret = new ByteArrayOutputStream(), publicKey = new ByteArrayOutputStream();
        pair.writeOpenSSHv1PrivateKey(secret, null); pair.writePublicKey(publicKey, "widget-test"); pair.dispose();
        byte[] key = secret.toByteArray();
        try (Git bare = Git.init().setBare(true).setDirectory(bareDir).call();
             Git seed = Git.init().setDirectory(seedDir).call();
             SshGitServerFixture server = new SshGitServerFixture(bare.getRepository(), temp.newFolder("server").toPath())) {
            Files.write(new File(seedDir, "note.txt").toPath(), "initial".getBytes(StandardCharsets.UTF_8));
            seed.add().addFilepattern(".").call();
            seed.commit().setMessage("seed").setAuthor("Widget", "widget@example.invalid").call();
            seed.push().setRemote(bareDir.toURI().toString()).call();
            server.authorizePublicKey(publicKey.toString("UTF-8")); server.start();
            ProjectModel project = new ProjectModel("ssh://git@127.0.0.1:" + server.port() + "/notes.git", "", "", "unused");
            project.folderName = "widget-project"; project.useSshKeyAuthentication("git", server.port());
            SshHostTrustCoordinator trust = new SshHostTrustCoordinator(new FileTrustedHostRepository(new File(files, "hosts"), new Gson()));
            SshIdentityRepository identities = new SshIdentityRepository() {
                public void save(SshIdentityMetadata m, byte[] k) { }
                public SshIdentityMetadata metadata() { return new SshIdentityMetadata("Ed25519", 256, "test", false); }
                public byte[] loadPrivateKey() { return key.clone(); }
                public boolean contains() { return true; }
                public void delete() { }
            };
            SshPassphraseRepository passphrases = new SshPassphraseRepository() {
                public void save(byte[] p) { }
                public byte[] load() { return null; }
                public boolean contains() { return false; }
                public void delete() { }
            };
            ProjectTransportAuthenticationFactory auth = new ProjectTransportAuthenticationFactory(
                    new SshIdentityMaterialLoader(identities, passphrases), trust);
            WidgetSyncStore store = new WidgetSyncStore(new WidgetSyncBatchTest.Memory(), "test");
            AtomicReference<Exception> lastFailure = new AtomicReference<>();
            WidgetSyncBatch.Execute operation = current -> {
                Exception failure = null;
                try {
                    GitService git = new GitService(5);
                    if (ManualSyncRequest.status(files, current) == ProjectModel.STATUS_TO_CLONE)
                        git.cloneRepositoryInRoot(files, current, auth);
                    else git.syncRepository(new File(files, current.folderName), current, auth);
                } catch (Exception error) { failure = error; }
                lastFailure.set(failure); return WidgetProjectOutcome.from(current, failure);
            };
            WidgetSyncBatch batch = new WidgetSyncBatch(store, new ProjectExecutionGate(), new WidgetSyncBatch.Projects() {
                public List<String> load() { return Collections.singletonList(project.folderName); }
                public ProjectModel find(String id) { return project; }
            }, operation);
            run(batch, store);
            assertEquals(WidgetSyncState.Status.ATTENTION, store.read().status);
            assertEquals("ssh_unknown", store.read().items.get(0).reason);
            assertFalse(new File(files, project.folderName+"/.git").exists());
            assertTrue(trust.accept(((SshHostTrustRequiredException) lastFailure.get()).getRequest().getToken()));
            run(batch, store); assertEquals(WidgetSyncState.Status.SUCCESS, store.read().status);
            File checkout = new File(files, project.folderName);
            try (Git git = Git.open(checkout)) {
                git.getRepository().getConfig().setString("user", null, "name", "Widget");
                git.getRepository().getConfig().setString("user", null, "email", "widget@example.invalid");
                git.getRepository().getConfig().save();
            }
            Files.write(new File(checkout, "new.txt").toPath(), "from widget".getBytes(StandardCharsets.UTF_8));
            run(batch, store); assertEquals(WidgetSyncState.Status.SUCCESS, store.read().status);
            long previous = store.read().lastSuccess;
            server.rotateHostKey();
            project.repoUrl = "ssh://git@127.0.0.1:" + server.port() + "/notes.git";
            project.sshPort = server.port();
            run(batch, store);
            assertEquals("ssh_changed", store.read().items.get(0).reason);
            assertEquals(previous, store.read().lastSuccess);
            WidgetSyncState.Item missing = WidgetProjectOutcome.from(project,
                    new SshIdentityAccessException(SshIdentityAccessError.MISSING_IDENTITY));
            assertEquals(WidgetSyncState.Outcome.ATTENTION, missing.outcome);
            assertEquals("ssh_identity", missing.reason);
        } finally { Arrays.fill(key, (byte) 0); }
    }
    private void run(WidgetSyncBatch batch, WidgetSyncStore store) {
        batch.run(store.begin(System.currentTimeMillis()), () -> true, () -> false, () -> {});
    }
}
