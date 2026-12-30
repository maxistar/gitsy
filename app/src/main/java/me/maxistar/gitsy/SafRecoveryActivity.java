package me.maxistar.gitsy;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Explicit foreground-only decisions. The document picker never holds the project gate. */
public final class SafRecoveryActivity extends AppCompatActivity {
    static final String PROJECT = "project";
    private static final int SAVE_COPY = 41;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SafExportJournal.Review review;
    private boolean keepProvider;
    private String projectId;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        setTitle(R.string.saf_review);
        projectId = getIntent().getStringExtra(PROJECT);
        if (projectId == null) {
            finish();
            return;
        }
        // A recreated screen always reviews the latest bytes; old picker results are ignored.
        inspect(null);
    }

    private void inspect(Uri backup) {
        worker.execute(() -> {
            ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
            if (!gate.tryAcquire(projectId, ProjectExecutionGate.Source.RECOVERY)) {
                runOnUiThread(() -> closeWith(R.string.widget_sync_busy));
                return;
            }
            try {
                ProjectRepository repository = ProjectRepository.getInstance();
                repository.ensureProjectsLoaded(this);
                ProjectModel project = repository.findProject(projectId);
                if (project == null) throw new IOException();
                File registry = new File(getFilesDir(), projectId + ".json");
                SafExportJournal journal = new SafExportJournal(this, projectId,
                        Uri.parse(project.getFolderUri()), FileRegistry.loadRegistryFromFile(registry));
                if (backup != null) journal.decide(review, keepProvider, backup);
                SafExportJournal.Review next = journal.review();
                runOnUiThread(() -> showReview(next));
            } catch (IOException | RuntimeException failure) {
                runOnUiThread(() -> closeWith(R.string.saf_review_blocked));
            } finally {
                gate.release(projectId);
            }
        });
    }

    private void showReview(SafExportJournal.Review next) {
        if (isFinishing() || isDestroyed()) return;
        review = next;
        if (next == null) {
            closeWith(R.string.saf_review_retry);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.saf_review)
                .setMessage(getString(R.string.saf_review_details, next.relative))
                .setPositiveButton(R.string.saf_keep_git, (dialog, which) -> saveOther(false))
                .setNeutralButton(R.string.saf_keep_folder, (dialog, which) -> saveOther(true))
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> finish())
                .setOnCancelListener(dialog -> finish())
                .show();
    }

    private void saveOther(boolean useFolder) {
        keepProvider = useFolder;
        String filename = new File(review.relative).getName();
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, "copy-" + filename);
        try {
            startActivityForResult(save, SAVE_COPY);
        } catch (android.content.ActivityNotFoundException missing) {
            closeWith(R.string.saf_review_blocked);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SAVE_COPY || review == null) return;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        inspect(data.getData());
    }

    private void closeWith(int message) {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
