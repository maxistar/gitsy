package me.maxistar.gitsy;

import android.content.Context;
import android.content.SharedPreferences;

/** Author and committer for synchronization commits; blank values use a neutral fallback. */
final class CommitIdentity {
    static final String DEFAULT_NAME = "GitSy";
    static final String DEFAULT_EMAIL = "gitsy@localhost";
    private static final String PREFERENCES_NAME = "commit_identity";
    private static final String KEY_NAME = "name";
    private static final String KEY_EMAIL = "email";
    static final CommitIdentity FALLBACK = new CommitIdentity("", "");

    private final String name;
    private final String email;

    CommitIdentity(String name, String email) {
        this.name = name == null ? "" : name.trim();
        this.email = email == null ? "" : email.trim();
    }

    String name() { return name.isEmpty() ? DEFAULT_NAME : name; }
    String email() { return email.isEmpty() ? DEFAULT_EMAIL : email; }
    String savedName() { return name; }
    String savedEmail() { return email; }

    static CommitIdentity load(Context context) {
        SharedPreferences preferences = preferences(context);
        return new CommitIdentity(preferences.getString(KEY_NAME, ""),
                preferences.getString(KEY_EMAIL, ""));
    }

    void save(Context context) {
        preferences(context).edit().putString(KEY_NAME, name).putString(KEY_EMAIL, email).apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }
}
