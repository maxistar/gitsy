package me.maxistar.gitsy;

import com.google.gson.*;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import org.junit.Test;
import static org.junit.Assert.*;

public class OAuthClientTest {
    private static final String URL_GH = "https://github.com/team/notes.git";

    @Test public void callbackAndStateAreBoundToOneAttempt() throws Exception {
        assertTrue(OAuthDestination.matchesCallback(URI.create(OAuthClient.CALLBACK + "?code=fake")));
        for (String invalid : new String[]{"https://gitsy.de@other.example/oauth/gitlab/callback",
                "http://gitsy.de/oauth/gitlab/callback", OAuthClient.CALLBACK + "/other",
                OAuthClient.CALLBACK + "#fragment"}) {
            assertFalse(OAuthDestination.matchesCallback(URI.create(invalid)));
        }
        OAuthSession pending = new OAuthSession();
        pending.state = "attempt";
        pending.expires = 200;
        OAuthSession restored = new Gson().fromJson(new Gson().toJson(pending), OAuthSession.class);
        OAuthClient.validateState(restored, "attempt", 199);
        assertThrows(IOException.class, () -> OAuthClient.validateState(restored, "other", 100));
        assertThrows(IOException.class, () -> OAuthClient.validateState(restored, "attempt", 200));
    }

    @Test public void pollingAndSanitizedDenial() {
        OAuthSession pending = new OAuthSession();
        pending.interval = 5;
        assertTrue(OAuthClient.waiting(pending, "authorization_pending"));
        assertTrue(OAuthClient.waiting(pending, "slow_down"));
        assertEquals(10, pending.interval);
        assertFalse(OAuthClient.waiting(pending, "access_denied"));
        JsonObject denial = new JsonObject();
        denial.addProperty("error", "invalid_grant");
        denial.addProperty("error_description", "sensitive");
        Exception error = assertThrows(OAuthSession.Reconnect.class, () -> OAuthClient.tokens(denial));
        assertFalse(error.toString().contains("sensitive"));
    }

    @Test public void paginationPreservesFiltersAndEnvelope() throws Exception {
        assertEquals(101, OAuthClient.collectPages("https://api.github.com/user/installations",
                "installations", address -> {
                    JsonArray page = new JsonArray();
                    int size = address.endsWith("page=1") ? 100 : 1;
                    for (int i = 0; i < size; i++) page.add(i);
                    JsonObject json = new JsonObject();
                    json.add("installations", page);
                    return json;
                }).size());
        assertTrue(OAuthClient.collectPages("https://gitlab.com/api/v4/projects?membership=true",
                null, address -> {
                    assertTrue(address.endsWith("membership=true&per_page=100&page=1"));
                    return new JsonArray();
                }).isEmpty());
    }

    @Test public void writeAccessRequiresProviderEvidence() {
        JsonObject item = new JsonObject();
        item.addProperty("id", 1);
        item.addProperty("archived", false);
        item.addProperty("full_name", "team/notes");
        item.addProperty("clone_url", URL_GH);
        assertFalse(OAuthClient.parse("github:1", item).writable);
        JsonObject permissions = new JsonObject();
        permissions.addProperty("push", true);
        item.add("permissions", permissions);
        assertTrue(OAuthClient.parse("github:1", item).writable);
        item.addProperty("path_with_namespace", "group/team/notes");
        item.addProperty("http_url_to_repo", "https://gitlab.com/group/team/notes.git");
        JsonObject group = new JsonObject();
        permissions.add("group_access", group);
        group.addProperty("access_level", 20);
        assertFalse(OAuthClient.parse("gitlab:2", item).writable);
        group.addProperty("access_level", 30);
        assertTrue(OAuthClient.parse("gitlab:2", item).writable);
    }

    @Test public void transportBlocksCredentialRedirectsBeforeOpeningConnection() {
        assertFalse(OAuthDestination.valid("gitlab:1", 1, URL_GH));
        assertFalse(OAuthDestination.valid("github:1", 1, "https://github.com/org/../other.git"));
        OAuthTransport guard = new OAuthTransport(URL_GH);
        assertThrows(IOException.class, () -> guard.create(new URL("https://example.org/git-upload-pack")));
        assertThrows(IOException.class, () -> guard.create(new URL(URL_GH + "/../other.git/git-upload-pack")));
    }

    @Test public void projectsPersistOnlyReferences() {
        Gson gson = new GsonBuilder().registerTypeAdapter(ProjectModel.class, new ProjectJsonAdapter()).create();
        ProjectModel project = new ProjectModel(URL_GH, "name", "sensitive", "folder");
        project.bindOAuth("github:1", 15);
        String payload = gson.toJson(project);
        assertFalse(payload.contains("sensitive"));
        ProjectModel restored = gson.fromJson(payload, ProjectModel.class);
        assertEquals(ProjectAuthenticationType.OAUTH, restored.getAuthenticationType());
        assertEquals("github:1", restored.oauthAccount);
        assertEquals(15, restored.repositoryId);
        assertNull(restored.getPassword());
    }
}
