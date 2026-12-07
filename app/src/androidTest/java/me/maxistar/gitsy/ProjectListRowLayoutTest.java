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

        assertEquals(View.GONE, holder.compactStatusRow.getVisibility());
        assertEquals(View.VISIBLE, holder.fullStatusGroup.getVisibility());
        assertTrue(holder.statusFullView.getText().toString().contains("erneut zu versuchen"));
        assertTrue(holder.statusFullView.getLineCount() > 1);
        assertTrue(holder.statusFullView.getBottom() <= holder.filesFullView.getTop());
        assertTrue(holder.filesFullView.getText().toString().contains("files: 42"));
    }

    @Test public void shortReadyStateStaysRightAlignedBesideFileMetadata() {
        ProjectModel project = project(SyncFailureCategory.NONE);
        project.setStatus(ProjectModel.STATUS_READY);
        ProjectAdapter.ProjectViewHolder holder = bind(context, project);
        layoutAtWidth(holder.itemView, context, 320);

        assertEquals(View.VISIBLE, holder.compactStatusRow.getVisibility());
        assertEquals(View.GONE, holder.fullStatusGroup.getVisibility());
        assertTrue(holder.statusView.getText().toString().contains("ready"));
        assertTrue(holder.statusView.getRight() > holder.filesView.getLeft());
        assertTrue(holder.filesView.getText().toString().contains("files: 42"));
    }

    @Test public void activeRetryStatusTakesPrecedenceOverPersistedTransientFailure() {
        ProjectModel project = project(SyncFailureCategory.TRANSIENT);
        project.setStatus(ProjectModel.STATUS_SYNC_IN_PROGRESS);
        ProjectAdapter.ProjectViewHolder holder = bind(context, project);

        assertTrue(holder.statusView.getText().toString().contains("sync in progress"));
        assertFalse(holder.statusView.getText().toString().contains("Temporary sync failure"));
        assertEquals(View.GONE, holder.fullStatusGroup.getVisibility());
    }

    @Test public void credentialsRecoveryRemainsBelowProjectMetadata() {
        ProjectModel project = project(SyncFailureCategory.AUTHENTICATION);
        ProjectAdapter.ProjectViewHolder holder = bind(context, project);
        layoutAtWidth(holder.itemView, context, 320);

        assertEquals(View.VISIBLE, holder.checkCredentials.getVisibility());
        assertTrue(holder.checkCredentials.getTop() >= holder.filesFullView.getBottom());
        assertTrue(holder.filesFullView.getBottom() >= holder.statusFullView.getBottom());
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
                "secret", "content://folder/tree");
        project.folderName = "project-row";
        project.setStatus(ProjectModel.STATUS_SYNC_ERROR);
        project.setSyncFailureCategory(failure);
        project.setNumberFiles(42);
        project.setLastSync(System.currentTimeMillis() - 3L * 24L * 60L * 60L * 1000L);
        return project;
    }
}
