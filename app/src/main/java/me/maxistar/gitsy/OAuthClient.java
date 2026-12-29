package me.maxistar.gitsy;

import android.content.Context;
import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

final class OAuthClient {
    static final String GH = "https://github.com/login/";
    static final String GL = "https://gitlab.com/oauth/";
    static final String CALLBACK = "https://gitsy.de/oauth/gitlab/callback";
    final OAuthStore store;
    final String github;
    final String gitlab;
    final String slug;

    OAuthClient(Context context) {
        store = new OAuthStore(context);
        github = context.getString(R.string.githubClientId);
        gitlab = context.getString(R.string.gitlabClientId);
        slug = context.getString(R.string.githubAppSlug);
    }

    static String form(String... pairs) throws Exception {
        StringJoiner body = new StringJoiner("&");
        for (int i = 0; i < pairs.length; i += 2) {
            body.add(pairs[i] + "=" + URLEncoder.encode(pairs[i+1], "UTF-8"));
        }
        return body.toString();
    }

    private JsonElement request(String address, String body, String bearer) throws Exception {
        HttpsURLConnection http = (HttpsURLConnection) new URL(address).openConnection();
        http.setConnectTimeout(15000);
        http.setReadTimeout(20000);
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setRequestProperty("Accept", "application/json");
        try {
            if (bearer != null) http.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null) {
                http.setDoOutput(true);
                http.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream out = http.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = http.getResponseCode();
            if (bearer != null && (status == 403 || status == 404)
                    && !"0".equals(http.getHeaderField("X-RateLimit-Remaining"))
                    && http.getHeaderField("Retry-After") == null) throw new RepositoryDenied();
            if (bearer != null && status == 401) throw new OAuthSession.Reconnect();
            if (status != 200 && status != 400 && status != 401) throw new IOException();
            try (InputStream input = status == 200 ? http.getInputStream() : http.getErrorStream()) {
                if (input == null) throw new IOException();
                JsonElement response = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8));
                if (status != 200 && (!response.isJsonObject()
                        || !response.getAsJsonObject().has("error"))) throw new IOException();
                return response;
            }
        } catch (OAuthSession.Reconnect | RepositoryDenied denied) {
            throw denied;
        } catch (IOException | RuntimeException error) {
            throw new IOException("Provider request failed");
        } finally {
            http.disconnect();
        }
    }

    private JsonObject post(String url, String... pairs) throws Exception {
        return request(url, form(pairs), null).getAsJsonObject();
    }

    static OAuthSession tokens(JsonObject json) throws IOException {
        if (json.has("error")) {
            String error = json.get("error").getAsString();
            if ("invalid_grant".equals(error) || "bad_refresh_token".equals(error)) {
                throw new OAuthSession.Reconnect();
            }
            throw new IOException("Authorization failed");
        }
        OAuthSession result = new OAuthSession();
        result.access = json.get("access_token").getAsString();
        result.refresh = json.get("refresh_token").getAsString();
        result.expires = System.currentTimeMillis() + json.get("expires_in").getAsLong() * 1000;
        return result;
    }

    String access(String account) throws Exception {
        boolean gh = account.startsWith("github:");
        String key = OAuthStore.key(account);
        return OAuthSession.resolve(account, new OAuthSession.Records() {
            public OAuthSession load() throws Exception { return store.read(key); }
            public void save(OAuthSession value) throws Exception { store.write(key, value); }
            public OAuthSession refresh(String token) throws Exception {
                String url = gh ? GH + "oauth/access_token" : GL + "token";
                if (gh) {
                    return tokens(post(url, "client_id", github, "grant_type", "refresh_token",
                            "refresh_token", token));
                }
                return tokens(post(url, "client_id", gitlab, "grant_type", "refresh_token",
                        "refresh_token", token, "redirect_uri", CALLBACK));
            }
        }, System.currentTimeMillis());
    }

    void disconnect(String account) {
        synchronized (OAuthSession.lock(account)) {
            store.remove(OAuthStore.key(account));
        }
    }

    private static String random() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return encode(bytes);
    }

    private static String encode(byte[] bytes) {
        return android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE
                | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
    }

    String startGitLab() throws Exception {
        OAuthSession attempt = new OAuthSession();
        attempt.state = random();
        attempt.verifier = random();
        attempt.expires = System.currentTimeMillis() + 600000;
        String challenge = encode(MessageDigest.getInstance("SHA-256")
                .digest(attempt.verifier.getBytes(StandardCharsets.US_ASCII)));
        store.write("pending", attempt);
        return GL + "authorize?" + form("client_id", gitlab, "redirect_uri", CALLBACK,
                "response_type", "code", "state", attempt.state, "code_challenge", challenge,
                "code_challenge_method", "S256", "scope", "read_api write_repository");
    }

    static void validateState(OAuthSession pending, String state, long now) throws IOException {
        if (state == null || !state.equals(pending.state) || pending.expires <= now) throw new IOException();
    }

    String finishGitLab(String state, String code) throws Exception {
        OAuthSession pending;
        synchronized (OAuthStore.class) {
            pending = store.read("pending");
            validateState(pending, state, System.currentTimeMillis());
            store.remove("pending");
        }
        if (code == null || code.isEmpty()) throw new IOException();
        return connect(false, tokens(post(GL + "token", "client_id", gitlab,
                "code_verifier", pending.verifier, "code", code, "grant_type",
                "authorization_code", "redirect_uri", CALLBACK)));
    }

    OAuthSession startGitHub() throws Exception {
        JsonObject json = post(GH + "device/code", "client_id", github);
        OAuthSession attempt = new OAuthSession();
        attempt.device = json.get("device_code").getAsString();
        attempt.code = json.get("user_code").getAsString();
        attempt.interval = json.get("interval").getAsInt();
        attempt.expires = System.currentTimeMillis() + json.get("expires_in").getAsLong() * 1000;
        store.write("pending", attempt);
        return attempt;
    }

    static boolean waiting(OAuthSession attempt, String reason) {
        if ("slow_down".equals(reason)) {
            attempt.interval += 5;
            return true;
        }
        return "authorization_pending".equals(reason);
    }

    String poll(OAuthSession attempt) throws Exception {
        if (attempt.expires <= System.currentTimeMillis()) {
            synchronized (OAuthStore.class) {
                if (attempt.device.equals(store.read("pending").device)) store.remove("pending");
            }
            throw new IOException();
        }
        JsonObject json = post(GH + "oauth/access_token", "client_id", github,
                "device_code", attempt.device, "grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        synchronized (OAuthStore.class) {
            if (!attempt.device.equals(store.read("pending").device)) throw new IOException();
            if (json.has("error")) {
                String reason = json.get("error").getAsString();
                if (waiting(attempt, reason)) {
                    if ("slow_down".equals(reason)) store.write("pending", attempt);
                    return null;
                }
            }
            store.remove("pending");
        }
        return connect(true, tokens(json));
    }

    private String connect(boolean gh, OAuthSession session) throws Exception {
        String host = gh ? "https://api.github.com" : "https://gitlab.com/api/v4";
        long id = request(host + "/user", null, session.access).getAsJsonObject().get("id").getAsLong();
        if (id <= 0) throw new IOException();
        String account = (gh ? "github:" : "gitlab:") + id;
        synchronized (OAuthSession.lock(account)) {
            store.write(OAuthStore.key(account), session);
        }
        return account;
    }

    static final class Repo {
        long id;
        String name;
        String url;
        boolean writable;
    }

    static Repo parse(String account, JsonObject item) {
        boolean gh = account.startsWith("github:");
        Repo repo = new Repo();
        repo.id = item.get("id").getAsLong();
        repo.name = item.get(gh ? "full_name" : "path_with_namespace").getAsString();
        repo.url = item.get(gh ? "clone_url" : "http_url_to_repo").getAsString();
        if (!OAuthDestination.valid(account, repo.id, repo.url)) throw new IllegalArgumentException();
        JsonObject permissions = item.getAsJsonObject("permissions");
        if (permissions != null && !item.get("archived").getAsBoolean()) {
            if (gh) {
                repo.writable = permissions.has("push") && permissions.get("push").getAsBoolean();
            } else {
                for (String type : new String[]{"project_access", "group_access"}) {
                    if (permissions.has(type) && !permissions.get(type).isJsonNull()) {
                        repo.writable |= permissions.getAsJsonObject(type).get("access_level").getAsInt() >= 30;
                    }
                }
            }
        }
        return repo;
    }

    interface PageSource {
        JsonElement get(String url) throws Exception;
    }

    private List<JsonElement> pages(String address, String field, String token) throws Exception {
        return collectPages(address, field, url -> request(url, null, token));
    }

    static List<JsonElement> collectPages(String address, String field, PageSource source) throws Exception {
        List<JsonElement> items = new ArrayList<>();
        for (int page = 1; ; page++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            String query = address.contains("?") ? "&" : "?";
            JsonElement response = source.get(address + query + "per_page=100&page=" + page);
            JsonArray batch = field == null ? response.getAsJsonArray()
                    : response.getAsJsonObject().getAsJsonArray(field);
            for (JsonElement element : batch) items.add(element);
            if (batch.size() < 100) return items;
        }
    }

    void verifyRepository(ProjectModel project, String token) throws Exception {
        String account = project.oauthAccount;
        String endpoint = account.startsWith("github:")
                ? "https://api.github.com/repositories/" : "https://gitlab.com/api/v4/projects/";
        Repo repo = parse(account, request(endpoint + project.repositoryId, null, token).getAsJsonObject());
        if (!repo.writable || repo.id != project.repositoryId || !repo.url.equals(project.getRepoUrl())) {
            throw new RepositoryDenied();
        }
    }

    static final class RepositoryDenied extends IOException {
        RepositoryDenied() { super("Repository access denied"); }
    }

    List<Repo> repositories(String account) throws Exception {
        String token = access(account);
        List<JsonElement> items = new ArrayList<>();
        if (account.startsWith("github:")) {
            String url = "https://api.github.com/user/installations";
            for (JsonElement installation : pages(url, "installations", token)) {
                long id = installation.getAsJsonObject().get("id").getAsLong();
                items.addAll(pages(url + "/" + id + "/repositories", "repositories", token));
            }
        } else {
            items = pages("https://gitlab.com/api/v4/projects?membership=true&archived=false&order_by=last_activity_at",
                    null, token);
        }
        List<Repo> repos = new ArrayList<>();
        for (JsonElement item : items) repos.add(parse(account, item.getAsJsonObject()));
        return repos;
    }
}
