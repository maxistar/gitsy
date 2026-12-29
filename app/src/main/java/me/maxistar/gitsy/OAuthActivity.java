package me.maxistar.gitsy;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;

public final class OAuthActivity extends AppCompatActivity {
    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private OAuthClient client;
    private LinearLayout panel;
    private String expected;
    private long boundId;
    private String active;
    private int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        client = new OAuthClient(this);
        setTitle(R.string.oauth_choose);
        ScrollView scroll = new ScrollView(this);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int inset = (int) (20 * getResources().getDisplayMetrics().density);
        panel.setPadding(inset, inset, inset, inset);
        scroll.addView(panel);
        setContentView(scroll);
        expected = getIntent().getStringExtra("account");
        boundId = getIntent().getLongExtra("repository", 0);
        if (state != null) {
            expected = state.getString("expected");
            boundId = state.getLong("boundId");
            active = state.getString("active");
        }
        if (getIntent().hasExtra("state")) onNewIntent(getIntent());
        else resumeAttempt();
    }

    private void resumeAttempt() {
        run(() -> {
            OAuthSession pending = null;
            try { pending = client.store.read("pending"); }
            catch (OAuthSession.Reconnect ignored) { }
            OAuthSession attempt = pending;
            if ((expected == null || expected.startsWith("github:")) && attempt != null && attempt.device != null && attempt.expires > System.currentTimeMillis()) {
                return () -> device(attempt);
            }
            return active == null ? this::accounts : () -> browse(active);
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("expected", expected);
        state.putLong("boundId", boundId);
        state.putString("active", active);
        super.onSaveInstanceState(state);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String state = intent.getStringExtra("state");
        String code = intent.getStringExtra("code");
        intent.removeExtra("code");
        intent.removeExtra("state");
        run(() -> {
            String account = client.finishGitLab(state, code);
            return () -> connected(account);
        });
    }

    @Override protected void onDestroy() {
        generation++;
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (active != null) accounts();
        else {
            cancelAttempt();
            super.onBackPressed();
        }
    }

    private void cancelAttempt() {
        generation++;
        work.execute(() -> client.store.remove("pending"));
    }

    private void clear() {
        generation++;
        panel.removeAllViews();
    }

    private TextView label(String value) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(16);
        panel.addView(text);
        return text;
    }

    private void button(String title, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setEnabled(click != null);
        button.setOnClickListener(v -> click.run());
        panel.addView(button);
    }

    private void browser(String address) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(address));
        intent.addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        Bundle extras = new Bundle();
        extras.putBinder("android.support.customtabs.extra.SESSION", null);
        intent.putExtras(extras);
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException missingBrowser) {
            label(getString(R.string.oauth_error));
        }
    }

    private void run(Callable<Runnable> action) {
        clear();
        int request = generation;
        label(getString(R.string.oauth_loading));
        button(getString(android.R.string.cancel), () -> {
            cancelAttempt();
            accounts();
        });
        work.execute(() -> {
            Runnable next;
            try { next = action.call(); }
            catch (Exception failure) {
                next = () -> {
                    accounts();
                    label(getString(R.string.oauth_error));
                };
            }
            Runnable show = next;
            main.post(() -> {
                if (request == generation && !isFinishing() && !isDestroyed()) show.run();
            });
        });
    }

    private void accounts() {
        clear();
        active = null;
        label(getString(R.string.oauth_accounts));
        for (String account : client.store.accounts()) {
            if (expected != null && !expected.equals(account)) continue;
            button(account, () -> browse(account));
            button(getString(R.string.oauth_disconnect, account), () -> confirmDisconnect(account));
        }
        if (expected == null || expected.startsWith("github:")) {
            if (!client.github.isEmpty() && !client.slug.isEmpty()) {
                manage();
                button(getString(R.string.oauth_connect, "GitHub"), () -> run(() -> {
                    OAuthSession attempt = client.startGitHub();
                    return () -> device(attempt);
                }));
            } else label("GitHub · " + getString(R.string.oauth_disabled));
        }
        if (expected == null || expected.startsWith("gitlab:")) {
            if (!client.gitlab.isEmpty()) {
                label(getString(R.string.oauth_scope));
                button(getString(R.string.oauth_connect, "GitLab"), () -> run(() -> {
                    String address = client.startGitLab();
                    return () -> {
                        accounts();
                        browser(address);
                        button(getString(android.R.string.cancel), this::cancelAttempt);
                    };
                }));
            } else label("GitLab · " + getString(R.string.oauth_disabled));
        }
    }

    private void manage() {
        button(getString(R.string.oauth_install),
                () -> browser("https://github.com/apps/" + client.slug + "/installations/new"));
    }

    private void confirmDisconnect(String account) {
        StringBuilder message = new StringBuilder(getString(R.string.oauth_affected));
        for (ProjectModel project : ProjectRepository.getInstance().ensureProjectsLoaded(this)) {
            if (account.equals(project.oauthAccount)) message.append("\n").append(project.getRepoUrl());
        }
        new AlertDialog.Builder(this).setTitle(getString(R.string.oauth_disconnect, account))
                .setMessage(message).setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.oauth_grants, (dialog, which) -> browser(
                        account.startsWith("github:") ? "https://github.com/settings/apps/authorizations"
                                : "https://gitlab.com/-/user_settings/applications"))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> run(() -> {
                    client.disconnect(account);
                    return this::accounts;
                })).show();
    }

    private void device(OAuthSession attempt) {
        clear();
        label(getString(R.string.oauth_code));
        TextView code = label(attempt.code);
        code.setTextSize(26);
        code.setTextIsSelectable(true);
        code.setSaveEnabled(false);
        button("github.com/login/device", () -> browser(OAuthClient.GH + "device"));
        button(getString(android.R.string.cancel), () -> {
            cancelAttempt();
            accounts();
        });
        int request = generation;
        main.postDelayed(() -> {
            if (generation != request || isFinishing()) return;
            work.execute(() -> {
                try {
                    String account = client.poll(attempt);
                    main.post(() -> {
                        if (request != generation) return;
                        if (account == null) device(attempt);
                        else connected(account);
                    });
                } catch (Exception error) {
                    main.post(() -> {
                        if (request == generation) {
                            accounts();
                            label(getString(R.string.oauth_error));
                        }
                    });
                }
            });
        }, attempt.interval * 1000L);
    }

    private void connected(String account) {
        if (expected != null && !expected.equals(account)) {
            accounts();
            label(getString(R.string.oauth_error));
            return;
        }
        ProjectRepository repository = ProjectRepository.getInstance();
        synchronized (repository) {
            boolean changed = false;
            for (ProjectModel project : repository.ensureProjectsLoaded(this)) {
                if (account.equals(project.oauthAccount)
                        && project.getSyncFailureCategory() == SyncFailureCategory.AUTHENTICATION) {
                    project.setSyncFailureCategory(SyncFailureCategory.NONE);
                    if (project.getStatus() == ProjectModel.STATUS_SYNC_ERROR) project.setStatus(ProjectModel.STATUS_READY);
                    changed = true;
                }
            }
            if (changed) repository.saveProjects(this);
        }
        browse(account);
    }

    private void browse(String account) {
        active = account;
        run(() -> {
            List<OAuthClient.Repo> repos = client.repositories(account);
            return () -> picker(account, repos);
        });
    }

    private void picker(String account, List<OAuthClient.Repo> repos) {
        clear();
        label(account);
        if (account.startsWith("github:")) manage();
        button(getString(R.string.oauth_reload), () -> browse(account));
        EditText search = new EditText(this);
        search.setHint(R.string.oauth_search);
        panel.addView(search);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        panel.addView(rows);
        Runnable filter = () -> {
            rows.removeAllViews();
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            for (OAuthClient.Repo repo : repos) {
                if (boundId != 0 && boundId != repo.id) continue;
                if (!repo.name.toLowerCase(Locale.ROOT).contains(query)) continue;
                Button row = new Button(this);
                row.setAllCaps(false);
                row.setText(repo.writable ? repo.name : getString(R.string.oauth_readonly_row, repo.name));
                row.setEnabled(repo.writable);
                row.setOnClickListener(v -> {
                    setResult(RESULT_OK, new Intent().putExtra("account", account)
                            .putExtra("repository", repo.id).putExtra("address", repo.url));
                    finish();
                });
                rows.addView(row);
            }
            if (rows.getChildCount() == 0) {
                TextView empty = new TextView(this);
                empty.setText(R.string.oauth_empty);
                rows.addView(empty);
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { filter.run(); }
        });
        filter.run();
    }
}
