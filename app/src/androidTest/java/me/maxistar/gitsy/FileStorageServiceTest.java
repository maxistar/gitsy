package me.maxistar.gitsy;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;

import androidx.documentfile.provider.DocumentFile;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class FileStorageServiceTest {
    private static final String SOURCE = "connected-test-source";
    private Context context;
    private FileStorageService storage;
    private Uri treeUri;
    private Context testContext;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        testContext = InstrumentationRegistry.getInstrumentation().getContext();
        storage = new FileStorageService();
        treeUri = DocumentsContract.buildTreeDocumentUri(TestDocumentsProvider.AUTHORITY, TestDocumentsProvider.ROOT_ID);
        setProviderFailures(false, false, false, false);
        grantTreeAccess(context.getPackageName());
        grantTreeAccess(testContext.getPackageName());
        storage.deleteLocalDirectoryRecursively(context, SOURCE);
        clearDocuments();
        assertTrue(localRoot().mkdirs() || localRoot().isDirectory());
    }

    @After
    public void tearDown() {
        setProviderFailures(false, false, false, false);
        storage.deleteLocalDirectoryRecursively(context, SOURCE);
        clearDocuments();
        testContext.revokeUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    }

    @Test
    public void controlledProviderSupportsDocumentLifecycleAndUnicode() throws Exception {
        DocumentFile root = requireRoot();
        DocumentFile directory = root.createDirectory("вложенная папка");
        assertNotNull(directory);
        DocumentFile file = directory.createFile("text/plain", "заметка с пробелом.md");
        assertNotNull(file);
        write(file, "first");
        assertEquals("first", read(file));
        write(file, "replacement");
        assertEquals("replacement", read(file));
        assertTrue(file.delete());
        assertNull(directory.findFile("заметка с пробелом.md"));
    }

    @Test
    public void copyToSafAndBackUsesOwnedFixture() throws Exception {
        writeLocal("note.md", "top level");
        writeLocal("nested/empty.md", "");
        writeLocal("nested/заметка.md", "unicode");

        assertEquals(3, storage.copyToSaf(context, SOURCE, treeUri));
        DocumentFile root = requireRoot();
        assertNotNull(root.findFile("note.md"));
        assertNotNull(root.findFile("nested"));

        storage.deleteLocalDirectoryRecursively(context, SOURCE);
        assertTrue(localRoot().mkdirs());
        storage.copyFromSaf(context, treeUri, SOURCE);
        assertEquals("top level", readLocal("note.md"));
        assertEquals("unicode", readLocal("nested/заметка.md"));
        assertEquals("", readLocal("nested/empty.md"));
    }

    @Test
    public void unavailableProviderFailsWithoutTouchingOwnedFixture() throws Exception {
        writeLocal("preserved.md", "preserved");
        Uri unavailable = DocumentsContract.buildTreeDocumentUri("me.maxistar.gitsync.missing.documents", "root");
        try {
            storage.copyFromSaf(context, unavailable, SOURCE);
            fail("Expected unavailable provider to fail");
        } catch (RuntimeException expected) {
            assertEquals("preserved", readLocal("preserved.md"));
            assertEquals(0, requireRoot().listFiles().length);
        }
    }

    @Test
    public void failedExportDoesNotCommitRegistryAndRetryCopiesFile() throws Exception {
        writeLocal("retry.md", "retry content");
        setProviderFailures(false, false, true, false);
        try {
            storage.copyToSaf(context, SOURCE, treeUri);
            fail("Expected SAF output failure");
        } catch (IOException expected) {
            assertFalse(new File(context.getFilesDir(), SOURCE + ".json").exists());
        }

        setProviderFailures(false, false, false, false);
        assertEquals(1, storage.copyToSaf(context, SOURCE, treeUri));
        assertEquals("retry content", read(requireRoot().findFile("retry.md")));
    }

    @Test
    public void failedReplacementKeepsCommittedRegistryAndRetryUpdatesDocument() throws Exception {
        writeLocal("note.md", "before");
        storage.copyToSaf(context, SOURCE, treeUri);
        File registry = new File(context.getFilesDir(), SOURCE + ".json");
        byte[] committedRegistry = Files.readAllBytes(registry.toPath());

        writeLocal("note.md", "after with more data");
        setProviderFailures(false, false, true, false);
        try {
            storage.copyToSaf(context, SOURCE, treeUri);
            fail("Expected SAF replacement failure");
        } catch (IOException expected) {
            assertArrayEquals(committedRegistry, Files.readAllBytes(registry.toPath()));
        }

        setProviderFailures(false, false, false, false);
        storage.copyToSaf(context, SOURCE, treeUri);
        assertEquals("after with more data", read(requireRoot().findFile("note.md")));
    }

    @Test
    public void failedImportPreservesPreviousLocalFileAndRegistry() throws Exception {
        writeLocal("note.md", "local");
        storage.copyToSaf(context, SOURCE, treeUri);
        File registry = new File(context.getFilesDir(), SOURCE + ".json");
        byte[] committedRegistry = Files.readAllBytes(registry.toPath());
        DocumentFile remote = requireRoot().findFile("note.md");
        write(remote, "remote content is longer");

        setProviderFailures(false, true, false, false);
        try {
            storage.copyFromSaf(context, treeUri, SOURCE);
            fail("Expected SAF input failure");
        } catch (IOException expected) {
            assertEquals("local", readLocal("note.md"));
            assertArrayEquals(committedRegistry, Files.readAllBytes(registry.toPath()));
        }

        setProviderFailures(false, false, false, false);
        storage.copyFromSaf(context, treeUri, SOURCE);
        assertEquals("remote content is longer", readLocal("note.md"));
    }

    @Test
    public void safImportFailureReachesSyncCoordinatorAsProjectFailure() throws Exception {
        writeLocal("note.md", "local copy");
        DocumentFile remote = requireRoot().createFile("text/plain", "note.md");
        assertNotNull(remote);
        write(remote, "remote data");
        setProviderFailures(false, true, false, false);

        ProjectModel project = new ProjectModel("https://example.invalid/repo.git", "", "", treeUri.toString());
        project.folderName = SOURCE;
        project.setStatus(ProjectModel.STATUS_READY);
        ProjectSyncRunner.Result result = new ProjectSyncRunner(context, storage,
                new GitService(), new SyncFailureClassifier()).synchronize(project, phase -> {});

        assertFalse(result.isSuccess());
        assertEquals(ProjectModel.STATUS_SYNC_ERROR, project.getStatus());
        assertEquals(SyncFailureCategory.FOLDER_ACCESS, project.getSyncFailureCategory());
        assertEquals("local copy", readLocal("note.md"));
    }

    @Test
    public void genericTransferIoFailureIsNotReportedAsMissingFolderPermission() {
        FileStorageService failingStorage = new FileStorageService() {
            @Override public void copyFromSaf(Context context, Uri treeUri, String destinationDirName)
                    throws IOException {
                throw new IOException("injected transfer I/O failure");
            }
        };
        ProjectModel project = new ProjectModel("https://example.invalid/repo.git", "", "", treeUri.toString());
        project.folderName = SOURCE;
        project.setStatus(ProjectModel.STATUS_READY);

        ProjectSyncRunner.Result result = new ProjectSyncRunner(context, failingStorage,
                new GitService(), new SyncFailureClassifier()).synchronize(project, phase -> {});

        assertFalse(result.isSuccess());
        assertEquals(ProjectModel.STATUS_SYNC_ERROR, project.getStatus());
        assertNotEquals(SyncFailureCategory.FOLDER_ACCESS, project.getSyncFailureCategory());
    }

    @Test
    public void nullProviderQueryIsNotReportedAsRevokedFolderPermission() throws Exception {
        writeLocal("note.md", "local note");
        ProjectModel project = new ProjectModel("https://example.invalid/repo.git", "", "", treeUri.toString());
        project.folderName = SOURCE;
        project.setStatus(ProjectModel.STATUS_READY);
        setProviderQueryFailure(true);

        ProjectSyncRunner.Result result = new ProjectSyncRunner(context, storage,
                new GitService(), new SyncFailureClassifier()).synchronize(project, phase -> {});

        assertFalse(result.isSuccess());
        assertEquals(ProjectModel.STATUS_SYNC_ERROR, project.getStatus());
        assertNotEquals(SyncFailureCategory.FOLDER_ACCESS, project.getSyncFailureCategory());
    }

    @Test
    public void nullQueryForTrackedObsidianDirectoryIsNotReportedAsUnavailableFolder() throws Exception {
        File obsidian = new File(localRoot(), ".obsidian");
        assertTrue(obsidian.mkdir());
        Files.write(new File(obsidian, "workspace.json").toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        storage.copyToSaf(context, SOURCE, treeUri);

        setProviderQueryFailure(true);
        // The tracked directory's registry entry is enough to identify it as a
        // directory. An unnecessary DocumentFile query used to turn a null Cursor
        // into "Tracked SAF directory is unavailable: .obsidian" here.
        assertEquals(1, storage.copyToSaf(context, SOURCE, treeUri));
    }

    @Test
    public void rejectedDeleteDoesNotCommitRegistryAndRetryRemovesDocument() throws Exception {
        writeLocal("remove.md", "remove me");
        storage.copyToSaf(context, SOURCE, treeUri);
        File registry = new File(context.getFilesDir(), SOURCE + ".json");
        byte[] committedRegistry = Files.readAllBytes(registry.toPath());
        assertTrue(new File(localRoot(), "remove.md").delete());

        setProviderFailures(false, false, false, true);
        try {
            storage.copyToSaf(context, SOURCE, treeUri);
            fail("Expected SAF delete failure");
        } catch (Exception expected) {
            assertNotNull(requireRoot().findFile("remove.md"));
            assertArrayEquals(committedRegistry, Files.readAllBytes(registry.toPath()));
        }

        setProviderFailures(false, false, false, false);
        storage.copyToSaf(context, SOURCE, treeUri);
        assertNull(requireRoot().findFile("remove.md"));
    }

    @Test
    public void createFailureIsReported() throws Exception {
        writeLocal("new.md", "new");
        setProviderFailures(true, false, false, false);
        try {
            storage.copyToSaf(context, SOURCE, treeUri);
            fail("Expected SAF create failure");
        } catch (IOException expected) {
            assertFalse(new File(context.getFilesDir(), SOURCE + ".json").exists());
        }
    }

    @Test
    public void malformedExistingRegistryIsPreservedAndReported() throws Exception {
        File registry = new File(context.getFilesDir(), SOURCE + ".json");
        Files.write(registry.toPath(), "{broken".getBytes(StandardCharsets.UTF_8));
        byte[] before = Files.readAllBytes(registry.toPath());
        try {
            storage.copyToSaf(context, SOURCE, treeUri);
            fail("Expected malformed transfer registry failure");
        } catch (IOException expected) {
            assertArrayEquals(before, Files.readAllBytes(registry.toPath()));
        }
    }

    @Test
    public void atomicRegistryWriteFailurePreservesPreviousRegistry() throws Exception {
        File registryFile = new File(context.getFilesDir(), SOURCE + ".json");
        FileRegistry original = new FileRegistry();
        original.rootEntry.getFiles().put("kept.md", new FileInfoEntry("kept.md", FileInfoEntry.NODE_FILE));
        FileRegistry.saveRegistryToFile(original, registryFile);
        byte[] before = Files.readAllBytes(registryFile.toPath());

        android.util.AtomicFile failing = new android.util.AtomicFile(registryFile) {
            @Override public FileOutputStream startWrite() throws IOException {
                throw new IOException("injected atomic-write failure");
            }
        };
        try {
            FileRegistry.saveRegistryToFile(new FileRegistry(), failing);
            fail("Expected registry write failure");
        } catch (IOException expected) {
            assertArrayEquals(before, Files.readAllBytes(registryFile.toPath()));
            assertTrue(FileRegistry.loadRegistryFromFile(registryFile).rootEntry.getFiles().containsKey("kept.md"));
        }
    }

    private DocumentFile requireRoot() {
        DocumentFile root = DocumentFile.fromTreeUri(context, treeUri);
        assertNotNull(root);
        assertTrue(root.exists());
        return root;
    }

    private void setProviderFailures(boolean create, boolean read, boolean write, boolean delete) {
        android.os.Bundle settings = new android.os.Bundle();
        settings.putBoolean("create", create);
        settings.putBoolean("read", read);
        settings.putBoolean("write", write);
        settings.putBoolean("delete", delete);
        settings.putBoolean("query", false);
        context.getContentResolver().call(treeUri, "testSetFailures", null, settings);
    }

    private void setProviderQueryFailure(boolean query) {
        android.os.Bundle settings = new android.os.Bundle();
        settings.putBoolean("query", query);
        context.getContentResolver().call(treeUri, "testSetFailures", null, settings);
    }

    private void grantTreeAccess(String packageName) {
        testContext.grantUriPermission(
                packageName,
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
    }

    private void clearDocuments() {
        DocumentFile root = DocumentFile.fromTreeUri(context, treeUri);
        if (root == null || !root.exists()) return;
        for (DocumentFile child : root.listFiles()) assertTrue("Could not delete " + child.getName(), child.delete());
    }

    private File localRoot() {
        return new File(context.getFilesDir(), SOURCE);
    }

    private void writeLocal(String relativePath, String contents) throws Exception {
        File file = new File(localRoot(), relativePath);
        File parent = file.getParentFile();
        assertNotNull(parent);
        assertTrue(parent.mkdirs() || parent.isDirectory());
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(contents.getBytes(StandardCharsets.UTF_8));
        }
    }

    private String readLocal(String relativePath) throws Exception {
        return new String(java.nio.file.Files.readAllBytes(new File(localRoot(), relativePath).toPath()), StandardCharsets.UTF_8);
    }

    private void write(DocumentFile file, String contents) throws Exception {
        try (OutputStream output = context.getContentResolver().openOutputStream(file.getUri(), "wt")) {
            assertNotNull(output);
            output.write(contents.getBytes(StandardCharsets.UTF_8));
        }
    }

    private String read(DocumentFile file) throws Exception {
        try (InputStream input = context.getContentResolver().openInputStream(file.getUri())) {
            assertNotNull(input);
            byte[] buffer = new byte[1024];
            int count = input.read(buffer);
            return count < 0 ? "" : new String(buffer, 0, count, StandardCharsets.UTF_8);
        }
    }
}
