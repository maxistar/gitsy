package me.maxistar.gitsy;

import android.content.ClipboardManager;
import android.content.Context;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SshKeyGenerationLifecycleTest {
    private Context context;
    private EncryptedFileSshIdentityRepository identities;
    private SshIdentityImporter importer;
    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ValueEncryptor cipher = ServiceLocator.getInstance().getValueEncryptor();
        identities = new EncryptedFileSshIdentityRepository(context, cipher);
        importer = new SshIdentityImporter(new SshPrivateKeyParser(), identities,
                new EncryptedFileSshPassphraseRepository(context, cipher));
        importer.deleteGlobalIdentity();
        SshKeyOperation.INSTANCE.consumeResult();
    }
    @After public void tearDown() throws Exception { importer.deleteGlobalIdentity(); }

    @Test public void recreationKeepsOneOperationAndCopiesMatchingPublicKey() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), finished = new CountDownLatch(1);
        Runnable observer = () -> { if (!SshKeyOperation.INSTANCE.isRunning()) finished.countDown(); };
        SshKeyOperation.INSTANCE.observe(observer);
        SshIdentityImporter appImporter = importer;
        assertTrue(SshKeyOperation.INSTANCE.start(() -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new Exception("timeout");
            return new SshPrivateKeyGenerator(new SshPrivateKeyParser(), appImporter)
                    .generateAndStore(SshPrivateKeyGenerator.ED25519);
        }));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            scenario.recreate();
            onView(withId(R.id.settings_ssh_generate)).perform(scrollTo()).check(matches(not(isEnabled())));
            onView(withId(R.id.settings_ssh_import)).check(matches(not(isEnabled())));
            try { importer.deleteGlobalIdentity(); fail("conflicting delete allowed"); }
            catch (IllegalStateException expected) { }
            assertFalse(SshKeyOperation.INSTANCE.start(() -> null));
            release.countDown();
            assertTrue(finished.await(15, TimeUnit.SECONDS));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            copyPublicKeyWhenRendered();
            byte[] privateKey = identities.loadPrivateKey();
            com.jcraft.jsch.KeyPair pair = com.jcraft.jsch.KeyPair.load(new com.jcraft.jsch.JSch(), privateKey, null);
            java.io.ByteArrayOutputStream publicKey = new java.io.ByteArrayOutputStream();
            try { pair.writePublicKey(publicKey, "gitsy@android"); }
            finally { pair.dispose(); java.util.Arrays.fill(privateKey, (byte) 0); }
            String expected = publicKey.toString("UTF-8").trim();
            scenario.onActivity(activity -> {
                ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                assertEquals(expected, clipboard.getPrimaryClip().getItemAt(0).getText().toString());
                assertFalse(clipboard.getPrimaryClip().getItemAt(0).getText().toString().contains("PRIVATE"));
            });
            String fingerprint = identities.metadata().getFingerprint();
            scenario.recreate();
            assertEquals(fingerprint, identities.metadata().getFingerprint());
            onView(withId(R.id.settings_ssh_show_public)).perform(scrollTo()).check(matches(isDisplayed()));
        } finally {
            release.countDown();
            SshKeyOperation.INSTANCE.remove(observer);
        }
    }

    @Test public void returningAfterCompletionShowsCommittedIdentity() throws Exception {
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) { }
        CountDownLatch done = new CountDownLatch(1);
        Runnable observer = () -> { if (!SshKeyOperation.INSTANCE.isRunning()) done.countDown(); };
        SshKeyOperation.INSTANCE.observe(observer);
        SshIdentityImporter appImporter = importer;
        try {
            assertTrue(SshKeyOperation.INSTANCE.start(() -> new SshPrivateKeyGenerator(
                    new SshPrivateKeyParser(), appImporter).generateAndStore(SshPrivateKeyGenerator.RSA)));
            assertTrue(done.await(20, TimeUnit.SECONDS));
            String fingerprint = identities.metadata().getFingerprint();
            try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
                copyPublicKeyWhenRendered();
                scenario.recreate();
                assertEquals(fingerprint, identities.metadata().getFingerprint());
                onView(withId(R.id.settings_ssh_generate)).perform(scrollTo()).check(matches(isEnabled()));
            }
        } finally { SshKeyOperation.INSTANCE.remove(observer); }
    }

    @Test public void unavailableRestoredCiphertextNeedsConfirmationAndCancelPreservesIt() throws Exception {
        new SshPrivateKeyGenerator(new SshPrivateKeyParser(), importer).generateAndStore(SshPrivateKeyGenerator.ED25519);
        File file = new File(context.getFilesDir(), "ssh-identity/identity-v2.json");
        com.google.gson.JsonObject envelope = new com.google.gson.JsonParser().parse(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        envelope.addProperty("key", "v1:unavailable:unavailable");
        byte[] before = envelope.toString().getBytes(StandardCharsets.UTF_8);
        Files.write(file.toPath(), before);
        try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(SettingsActivity.class)) {
            onView(withId(R.id.settings_ssh_generate)).perform(scrollTo(), click());
            onView(withText(R.string.ssh_key_recovery_title)).check(matches(isDisplayed()));
            onView(withText(android.R.string.cancel)).perform(click());
            assertArrayEquals(before, Files.readAllBytes(file.toPath()));
            onView(withId(R.id.settings_ssh_generate)).perform(click());
            onView(withText(R.string.ssh_key_generate_continue)).perform(click());
            onView(withText(R.string.ssh_key_generate_continue)).perform(click());
            CountDownLatch done = new CountDownLatch(1);
            Runnable observer = () -> { if (!SshKeyOperation.INSTANCE.isRunning()) done.countDown(); };
            SshKeyOperation.INSTANCE.observe(observer);
            try {
                onView(withText(R.string.ssh_key_algorithm_ed25519)).perform(click());
                assertTrue(done.await(15, TimeUnit.SECONDS));
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                copyPublicKeyWhenRendered();
                assertEquals("Ed25519", identities.metadata().getAlgorithm());
                byte[] key = identities.loadPrivateKey();
                try { assertTrue(key.length > 0); } finally { java.util.Arrays.fill(key, (byte) 0); }
            } finally { SshKeyOperation.INSTANCE.remove(observer); }
        }
    }
    private void copyPublicKeyWhenRendered() {
        long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
        while (true) {
            try {
                onView(withText(R.string.ssh_key_copy_public)).perform(click()); return;
            } catch (androidx.test.espresso.NoMatchingViewException pendingRender) {
                if (android.os.SystemClock.elapsedRealtime() >= deadline) throw pendingRender;
                android.os.SystemClock.sleep(25);
            }
        }
    }

}
