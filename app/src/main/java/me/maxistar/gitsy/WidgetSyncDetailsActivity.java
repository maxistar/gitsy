package me.maxistar.gitsy;

import android.content.Intent;
import android.os.*;
import android.view.ViewGroup;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;

/** Viewing results never starts a sync or consumes an in-memory SSH trust decision. */
public final class WidgetSyncDetailsActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String rendered;
    private final Runnable refresh = new Runnable() {
        public void run() { render(); handler.postDelayed(this, 1000); }
    };
    @Override public void onCreate(Bundle state) { super.onCreate(state); setTitle(R.string.widget_sync_details); }
    @Override protected void onResume() {
        super.onResume();
        rendered = null; // Re-resolve project IDs after returning from setup or editing.
        if (new WidgetSyncStore(this).read().status == WidgetSyncState.Status.EMPTY
                && ProjectRepository.getInstance().ensureProjectsLoaded(this).isEmpty()) {
            startActivity(new Intent(this, EditProjectActivity.class)); finish(); return;
        }
        refresh.run();
    }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    private void render() {
        WidgetSyncState state = new WidgetSyncStore(this).read();
        String signature = new com.google.gson.Gson().toJson(state);
        if (signature.equals(rendered)) return;
        rendered = signature;
        ProjectRepository repository = ProjectRepository.getInstance();
        repository.ensureProjectsLoaded(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        text(content, WidgetSyncText.status(this, state));
        text(content, WidgetSyncText.lastSuccess(this, state));
        text(content, getString(R.string.widget_sync_recovery));
        for (WidgetSyncState.Item item : state.items) {
            if (item.outcome == WidgetSyncState.Outcome.SUCCESS) continue;
            int position = -1;
            java.util.List<ProjectModel> projects = repository.getProjects();
            for (int i = 0; i < projects.size(); i++) if (projects.get(i).getFolderName().equals(item.projectId)) position = i;
            text(content, getString(R.string.widget_sync_project_result,
                    position < 0 ? getString(R.string.widget_sync_removed) : getString(R.string.widget_sync_project, position + 1),
                    getString(WidgetSyncText.reason(item.reason))));
            if (position >= 0) {
                final String projectId = item.projectId;
                button(content, R.string.widget_sync_edit, () -> {
                    java.util.List<ProjectModel> current = repository.getProjects();
                    for (int i = 0; i < current.size(); i++) if (current.get(i).getFolderName().equals(projectId)) {
                        if (ServiceLocator.getInstance().getProjectExecutionGate().isActive(projectId)) {
                            Toast.makeText(this, R.string.widget_sync_busy, Toast.LENGTH_LONG).show(); return;
                        }
                        startActivity(new Intent(this, EditProjectActivity.class).putExtra("position", i)); return;
                    }
                });
            }
        }
        if (!repository.getProjects().isEmpty()) {
            Button retry = new Button(this);
            retry.setId(R.id.widget_retry);
            retry.setText(R.string.widget_retry);
            retry.setEnabled(state.status != WidgetSyncState.Status.RUNNING);
            retry.setOnClickListener(v -> {
                SyncAllWidgetProvider.request(this, () -> WidgetSyncService.connected(this),
                        command -> androidx.core.content.ContextCompat.startForegroundService(this, command));
                rendered = null; render();
            });
            content.addView(retry);
        }
        button(content, R.string.widget_sync_open, () -> startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.WIDGET_DETAILS, true)));
        button(content, R.string.ssh_key_settings_action, () -> startActivity(new Intent(this, SettingsActivity.class)));
        ScrollView scroll = new ScrollView(this); scroll.addView(content);
        setContentView(scroll);
    }
    private void text(LinearLayout parent, String text) {
        TextView view = new TextView(this); view.setText(text); view.setTextSize(16);
        view.setPadding(0, 8, 0, 8); parent.addView(view);
    }
    private void button(LinearLayout parent, int label, Runnable action) {
        Button button = new Button(this); button.setText(label); button.setOnClickListener(v -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
