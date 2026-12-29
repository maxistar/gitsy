package me.maxistar.gitsy;

import android.content.Context;
import android.content.Intent;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.File;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;

@RunWith(AndroidJUnit4.class)
public class OAuthAndroidTest {
    private final Context context = ApplicationProvider.getApplicationContext();

    @Test public void accountSurvivesReopeningAndDisconnectRemovesLocalSecrets() throws Exception {
        String account = "gitlab:9223372036854775806";
        OAuthClient client = new OAuthClient(context);
        String key = OAuthStore.key(account);
        assertFalse(client.store.accounts().contains(account));
        try {
            OAuthSession value = new OAuthSession();
            value.access = "fixture-access-value";
            value.refresh = "fixture-refresh-value";
            value.expires = System.currentTimeMillis() + 600000;
            client.store.write(key, value);
            File file = new File(context.getNoBackupFilesDir(), "oauth/" + key);
            byte[] data = new byte[(int) file.length()];
            try (java.io.DataInputStream input = new java.io.DataInputStream(new java.io.FileInputStream(file))) {
                input.readFully(data);
            }
            String stored = new String(data, StandardCharsets.UTF_8);
            assertFalse(stored.contains(value.access));
            assertFalse(stored.contains(value.refresh));
            assertEquals(value.access, new OAuthClient(context).access(account));
            client.disconnect(account);
            assertFalse(file.exists());
            assertThrows(OAuthSession.Reconnect.class, () -> client.access(account));
        } finally {
            client.disconnect(account);
        }
    }

    @Test public void projectEditorOpensProviderPicker() {
        Intent edit = new Intent(context, EditProjectActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (ActivityScenario<EditProjectActivity> scenario = ActivityScenario.launch(edit)) {
            onView(withId(R.id.authenticationTypeOAuth)).perform(click());
            onView(withId(R.id.repoUrlEditor)).check(matches(org.hamcrest.Matchers.not(isEnabled())));
            scenario.recreate();
            onView(withId(R.id.chooseRepository)).perform(click());
            onView(withText(R.string.oauth_accounts)).check(matches(isDisplayed()));
            OAuthClient client = new OAuthClient(context);
            if (!client.github.isEmpty() && !client.slug.isEmpty()) {
                onView(withText(R.string.oauth_install)).check(matches(isDisplayed()));
                onView(withText(context.getString(R.string.oauth_connect, "GitHub")))
                        .check(matches(isEnabled()));
            }
            if (!client.gitlab.isEmpty()) {
                onView(withText(R.string.oauth_scope)).check(matches(isDisplayed()));
                onView(withText(context.getString(R.string.oauth_connect, "GitLab")))
                        .check(matches(isEnabled()));
            }
            androidx.test.espresso.Espresso.pressBack();
            onView(withId(R.id.chooseRepository)).check(matches(isDisplayed()));
        }
    }
}
