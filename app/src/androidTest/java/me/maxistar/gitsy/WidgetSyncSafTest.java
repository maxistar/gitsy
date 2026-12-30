package me.maxistar.gitsy;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;

import androidx.documentfile.provider.DocumentFile;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.transport.URIish;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class WidgetSyncSafTest {
    private static final String PROJECT_ID = "widget_saf_project";
    private Context context;
    private Context testContext;
    private Uri treeUri;
    private File origin;
    private File seedDirectory;

    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        testContext = InstrumentationRegistry.getInstrumentation().getContext();
        treeUri = DocumentsContract.buildTreeDocumentUri(
                TestDocumentsProvider.AUTHORITY, TestDocumentsProvider.ROOT_ID);
        grant(context.getPackageName()); grant(testContext.getPackageName());
        clearDocuments();
        new FileStorageService().deleteLocalDirectoryRecursively(context, PROJECT_ID);
        deleteRecursively(new File(context.getCacheDir(), "widget-origin"));
        deleteRecursively(new File(context.getCacheDir(), "widget-seed"));
        origin = new File(context.getCacheDir(), "widget-origin");
        seedDirectory = new File(context.getCacheDir(), "widget-seed");
        createRepository();
        new File(context.getNoBackupFilesDir(), "widget-sync.json").delete();
        context.deleteFile("projects.json");
        ProjectRepository.getInstance().loadProjects(context);
    }

    @After public void tearDown() {
        new FileStorageService().deleteLocalDirectoryRecursively(context, PROJECT_ID);
        deleteRecursively(origin); deleteRecursively(seedDirectory); clearDocuments();
        testContext.revokeUriPermission(treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    }

    @Test public void unresolvedWriteStopsBeforeGitAndPersistsReview() throws Exception {
        ProjectModel project = new ProjectModel(origin.toURI().toString(), "", "", treeUri.toString());
        project.folderName = PROJECT_ID;
        project.setStatus(ProjectModel.STATUS_READY);
        FileStorageService storage = new FileStorageService();
        storage.copyToSaf(context, PROJECT_ID, treeUri);
        File file = new File(context.getFilesDir(), PROJECT_ID + "/note.md");
        write(file, "new note");
        android.os.Bundle settings = new android.os.Bundle();
        settings.putInt("interruptAfter", 3);
        context.getContentResolver().call(treeUri, "testSetFailures", null, settings);
        try {
            storage.copyToSaf(context, PROJECT_ID, treeUri);
            fail("Expected provider interruption");
        } catch (java.io.IOException expected) {
            assertTrue(SafExportJournal.pending(context, PROJECT_ID));
        } finally {
            context.getContentResolver().call(treeUri, "testSetFailures", null, new android.os.Bundle());
        }
        ProjectRepository.getInstance().addProject(context, project);
        assertEquals(WidgetSyncState.Status.ATTENTION, runWidget(project).status);
        assertEquals(ProjectModel.STATUS_SYNC_ERROR, project.getStatus());
        assertEquals(SyncFailureCategory.SAF_RECOVERY, project.getSyncFailureCategory());
        assertFalse(new ScheduledProjectEligibility().isEligible(project));
        assertEquals(0, project.getLastSync());
        try (Git remote = Git.open(origin)) {
            assertEquals(1, count(remote.log().call()));
        }
        assertTrue(SafExportJournal.pending(context, PROJECT_ID));
    }

    @Test public void persistedSafProjectSynchronizesInWidgetAndReturnsSuccess()
            throws Exception {
        DocumentFile root = DocumentFile.fromTreeUri(context, treeUri);
        assertNotNull(root);
        DocumentFile note = root.createFile("text/plain", "note.md");
        assertNotNull(note);
        try (OutputStream output = context.getContentResolver().openOutputStream(note.getUri(), "wt")) {
            assertNotNull(output);
            output.write("changed overnight\n".getBytes(StandardCharsets.UTF_8));
        }

        ProjectModel project = new ProjectModel(origin.toURI().toString(), "", "", treeUri.toString());
        project.folderName = PROJECT_ID;
        project.setStatus(ProjectModel.STATUS_READY);
        ProjectRepository.getInstance().addProject(context, project);

        WidgetSyncState summary = runWidget(project);
        assertEquals(WidgetSyncState.Status.SUCCESS, summary.status);

        ProjectModel persisted = ProjectRepository.getInstance().findProject(PROJECT_ID);
        assertEquals(ProjectModel.STATUS_READY, persisted.getStatus());
        assertEquals(SyncFailureCategory.NONE, persisted.getSyncFailureCategory());
        assertTrue(persisted.getLastSync() > 0);
        try (Git originGit = Git.open(origin)) {
            assertEquals(2, count(originGit.log().call()));
        }
    }

    @Test public void unavailableSafFolderPersistsAttentionAndDoesNotRetry() {
        ProjectModel project = new ProjectModel(origin.toURI().toString(), "", "",
                DocumentsContract.buildTreeDocumentUri("missing.provider", "root").toString());
        project.folderName = PROJECT_ID;
        project.setStatus(ProjectModel.STATUS_READY);
        ProjectRepository.getInstance().addProject(context, project);
        WidgetSyncState summary = runWidget(project);
        assertEquals(WidgetSyncState.Status.ATTENTION, summary.status);
        assertEquals("folder_access", summary.items.get(0).reason);
        assertEquals(ProjectModel.STATUS_SYNC_ERROR, project.getStatus());
        assertEquals(SyncFailureCategory.FOLDER_ACCESS, project.getSyncFailureCategory());
    }

    @Test public void missingCloneUsesManualRecoveryAndExportsToSaf() throws Exception {
        new FileStorageService().deleteLocalDirectoryRecursively(context, PROJECT_ID);
        ProjectModel project = new ProjectModel(origin.toURI().toString(), "", "", treeUri.toString());
        project.folderName = PROJECT_ID; project.setStatus(ProjectModel.STATUS_CLONING_ERROR);
        ProjectRepository.getInstance().addProject(context, project);
        WidgetSyncState summary = runWidget(project);
        assertEquals(WidgetSyncState.Status.SUCCESS, summary.status);
        assertTrue(new File(context.getFilesDir(), PROJECT_ID + "/.git").isDirectory());
        assertNotNull(DocumentFile.fromTreeUri(context, treeUri).findFile("note.md"));
        assertEquals(ProjectModel.STATUS_READY, project.getStatus());
    }

    private WidgetSyncState runWidget(ProjectModel project) {
        WidgetSyncStore store = new WidgetSyncStore(context);
        String id = store.begin(System.currentTimeMillis());
        new WidgetSyncBatch(store, ServiceLocator.getInstance().getProjectExecutionGate(), new WidgetSyncBatch.Projects() {
            public java.util.List<String> load() { return java.util.Collections.singletonList(project.getFolderName()); }
            public ProjectModel find(String id) { return ProjectRepository.getInstance().findProject(id); }
        }, new WidgetProjectRunner(context, () -> {})::execute).run(id, () -> true, () -> false, () -> {});
        return store.read();
    }

    private void createRepository() throws Exception {
        try (Git ignored = Git.init().setBare(true).setDirectory(origin).call();
             Git seed = Git.init().setDirectory(seedDirectory).call()) {
            configure(seed);
            write(new File(seedDirectory, "note.md"), "initial\n");
            seed.add().addFilepattern(".").call(); seed.commit().setMessage("initial").call();
            seed.remoteAdd().setName("origin").setUri(new URIish(origin.toURI().toString())).call();
            seed.push().setRemote("origin").setPushAll().call();
        }
        File working = new File(context.getFilesDir(), PROJECT_ID);
        try (Git git = Git.cloneRepository().setURI(origin.toURI().toString())
                .setDirectory(working).call()) { configure(git); }
    }

    private void configure(Git git) throws Exception {
        git.getRepository().getConfig().setString("user", null, "name", "GitSy Test");
        git.getRepository().getConfig().setString("user", null, "email", "test@example.invalid");
        git.getRepository().getConfig().save();
    }

    private void write(File file, String value) throws Exception {
        File parent = file.getParentFile();
        assertNotNull(parent); assertTrue(parent.mkdirs() || parent.isDirectory());
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private int count(Iterable<?> values) { int count = 0; for (Object ignored : values) count++; return count; }

    private void grant(String packageName) {
        testContext.grantUriPermission(packageName, treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
    }

    private void clearDocuments() {
        DocumentFile root = DocumentFile.fromTreeUri(context, treeUri);
        if (root == null || !root.exists()) return;
        for (DocumentFile child : root.listFiles()) child.delete();
    }

    private boolean deleteRecursively(File file) {
        if (file == null || !file.exists()) return true;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        return file.delete();
    }
}
