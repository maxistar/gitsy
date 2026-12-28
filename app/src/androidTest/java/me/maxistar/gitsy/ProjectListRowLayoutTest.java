package me.maxistar.gitsy;

import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Collections;
import java.util.Locale;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ProjectListRowLayoutTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test public void longFailureStatusAndFileMetadataDoNotOverlapAtLargeTextScale() {
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.setLocale(Locale.GERMAN);
        configuration.fontScale = 1.35f;
        Context localized = context.createConfigurationContext(configuration);
        ProjectModel project = project(SyncFailureCategory.TRANSIENT);
        ProjectAdapter.ProjectViewHolder holder = bind(localized, project);
        layoutAtWidth(holder.itemView, localized, 320);
        assertEquals("Telefon › … › Работа › Notes", holder.heading.getText().toString());
        assertTrue(holder.heading.getTypeface().isBold());
        assertTrue(holder.heading.getTextSize() > holder.repository.getTextSize());
        assertEquals(project.getRepoUrl(), holder.repository.getText().toString());
        assertTrue(holder.heading.getBottom() <= holder.repository.getTop());
        assertTrue(holder.repository.getBottom() <= holder.fullStatusGroup.getTop());

        assertEquals(View.GONE, holder.compactStatusRow.getVisibility());
        assertEquals(View.VISIBLE, holder.fullStatusGroup.getVisibility());
        assertTrue(holder.statusFullView.getText().toString().contains("erneut zu versuchen"));
        assertTrue(holder.statusFullView.getLineCount() > 1);
        assertTrue(holder.statusFullView.getBottom() <= holder.filesFullView.getTop());
        assertTrue(holder.filesFullView.getText().toString().contains("Dateien: 42"));
    }

    @Test public void shortReadyStateStaysRightAlignedBesideFileMetadata() {
        ProjectModel project = project(SyncFailureCategory.NONE);
        project.setStatus(ProjectModel.STATUS_READY);
        ProjectAdapter.ProjectViewHolder holder = bind(context, project);
        layoutAtWidth(holder.itemView, context, 320);

        assertEquals(View.VISIBLE, holder.compactStatusRow.getVisibility());
        assertEquals(View.GONE, holder.fullStatusGroup.getVisibility());
        assertEquals(context.getString(R.string.project_status_ready), holder.statusView.getText().toString());
        assertTrue(holder.statusView.getRight() > holder.filesView.getLeft());
        assertTrue(holder.filesView.getText().toString().contains("files: 42"));
    }

    @Test public void activeRetryStatusTakesPrecedenceOverPersistedTransientFailure() {
        ProjectModel project = project(SyncFailureCategory.TRANSIENT);
        project.setStatus(ProjectModel.STATUS_SYNC_IN_PROGRESS);
        ProjectAdapter.ProjectViewHolder holder = bind(context, project);

        assertEquals(context.getString(R.string.project_status_syncing), holder.statusView.getText().toString());
        assertFalse(holder.statusView.getText().toString().contains("Temporary sync failure"));
        assertEquals(View.GONE, holder.fullStatusGroup.getVisibility());
    }

    @Test public void credentialsRecoveryRemainsBelowProjectMetadata() {
        ProjectModel project = project(SyncFailureCategory.AUTHENTICATION);
        project.folderUri = "content://missing.invalid/tree/123";
        ProjectAdapter.ProjectViewHolder holder = bind(context, project);
        layoutAtWidth(holder.itemView, context, 320);
        assertEquals(context.getString(R.string.folder_unknown), holder.heading.getText().toString());
        assertEquals(project.getRepoUrl(), holder.repository.getText().toString());

        assertEquals(View.VISIBLE, holder.checkCredentials.getVisibility());
        assertTrue(holder.checkCredentials.getTop() >= holder.filesFullView.getBottom());
        assertTrue(holder.filesFullView.getBottom() >= holder.statusFullView.getBottom());
    }

    @Test public void cloneProgressBelowFolderAndRemote() {
        ProjectModel p = project(SyncFailureCategory.NONE);
        p.setStatus(ProjectModel.STATUS_CLONING);
        p.setLastSync(0);
        p.setCloneProgress(new CloneProgress(CloneProgress.Stage.RECEIVING, 37, false));
        ProjectAdapter.ProjectViewHolder holder = bind(context, p);
        layoutAtWidth(holder.itemView, context, 320);
        assertTrue(holder.heading.getText().toString().endsWith("Работа › Notes"));
        assertEquals(p.getRepoUrl(), holder.repository.getText().toString());
        assertTrue(holder.statusView.getText().toString().contains("37"));
        assertFalse(holder.filesView.getText().toString().contains("42"));
    }

    private ProjectAdapter.ProjectViewHolder bind(Context themedContext, ProjectModel project) {
        RecyclerView parent = new RecyclerView(themedContext);
        parent.setLayoutManager(new LinearLayoutManager(themedContext));
        ProjectAdapter adapter = new ProjectAdapter(Collections.singletonList(project),
                new ProjectAdapter.OnProjectListener() {
                    @Override public void onProjectDelete(int position) { }
                    @Override public void onProjectCheckCredentials(int position) { }
                });
        ProjectAdapter.ProjectViewHolder holder = adapter.onCreateViewHolder(parent, 0);
        adapter.onBindViewHolder(holder, 0);
        return holder;
    }

    private void layoutAtWidth(View row, Context themedContext, int widthDp) {
        int width = (int) (widthDp * themedContext.getResources().getDisplayMetrics().density);
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, width, row.getMeasuredHeight());
    }

    private ProjectModel project(SyncFailureCategory failure) {
        ProjectModel project = new ProjectModel("https://example.invalid/repo.git", "user",
                "secret", "content://com.android.externalstorage.documents/tree/"
                        + android.net.Uri.encode("primary:Documents/Very long intermediate directory/Работа/Notes"));
        project.folderName = "project-row";
        project.setStatus(ProjectModel.STATUS_SYNC_ERROR);
        project.setSyncFailureCategory(failure);
        project.setNumberFiles(42);
        project.setLastSync(System.currentTimeMillis() - 3L * 24L * 60L * 60L * 1000L);
        return project;
    }
}
