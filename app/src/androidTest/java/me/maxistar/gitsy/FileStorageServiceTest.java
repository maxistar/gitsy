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
        } catch (IOException expected) {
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

    private void inject(String listing, String directory, int after) {
        android.os.Bundle settings = new android.os.Bundle();
        settings.putString("listing", listing);
        settings.putString("listingId", TestDocumentsProvider.ROOT_ID + directory);
        settings.putInt("interruptAfter", after);
        context.getContentResolver().call(treeUri, "testSetFailures", null, settings);
    }

    private ProjectModel fixtureProject() {
        ProjectModel project = new ProjectModel("https://example.invalid/repo.git", "", "", treeUri.toString());
        project.folderName = SOURCE;
        project.setLastSync(42);
        return project;
    }

    private SyncCoordinator.Result cycle(ProjectModel project, SyncCoordinator.GitSynchronizer git) {
        FileStorageService fresh = new FileStorageService();
        return new SyncCoordinator(
                p -> fresh.copyFromSaf(context, treeUri, SOURCE), git,
                p -> fresh.copyToSaf(context, SOURCE, treeUri), () -> 100, p -> {}).synchronize(project);
    }

    @Test public void incompleteScanPreventsAnyImportUntilComplete() throws Exception {
        writeLocal("a.md", "one");
        writeLocal("b.md", "two");
        writeLocal("nested/c.md", "three");
        storage.copyToSaf(context, SOURCE, treeUri);
        File registry = new File(context.getFilesDir(), SOURCE + ".json");
        byte[] before = Files.readAllBytes(registry.toPath());
        ProjectModel project = fixtureProject();
        inject("partial", "", -1);
        assertFalse(cycle(project, p -> fail("Git reached during loading")).isSuccess());
        assertEquals("two", readLocal("b.md"));
        inject(null, "", -1);
        assertTrue(requireRoot().findFile("a.md").delete());
        for (String fault : new String[]{"empty", "error", "interrupt"}) {
            inject(fault, "/nested", -1);
            assertFalse(cycle(project, p -> fail("Git reached during failed query")).isSuccess());
            assertEquals("one", readLocal("a.md"));
            assertEquals(42, project.getLastSync());
            assertArrayEquals(before, Files.readAllBytes(registry.toPath()));
        }
        inject(null, "", -1);
        assertTrue(cycle(project, p -> assertFalse(new File(localRoot(), "a.md").exists())).isSuccess());
        assertEquals("two", readLocal("b.md"));
        clearDocuments();
        assertTrue(cycle(project, p -> assertFalse(new File(localRoot(), "b.md").exists())).isSuccess());
        assertEquals(0, project.getNumberFiles());
    }

    @Test public void interruptedExportNeverImportsPartialNoteIntoGit() throws Exception {
        File remote = new File(context.getCacheDir(), SOURCE + "-remote");
        try (org.eclipse.jgit.api.Git seed = org.eclipse.jgit.api.Git.init().setDirectory(localRoot()).call()) {
            writeLocal("note.md", "original");
            seed.add().addFilepattern(".").call();
            seed.commit().setAuthor("Test", "test@example.invalid").setMessage("initial").call();
            try (org.eclipse.jgit.api.Git peer = org.eclipse.jgit.api.Git.cloneRepository()
                    .setURI(localRoot().toURI().toString()).setDirectory(remote).setBare(true).call()) {
                storage.copyToSaf(context, SOURCE, treeUri);
                ProjectModel project = fixtureProject();
                inject(null, "", 3);
                assertFalse(cycle(project, p -> {
                    writeLocal("note.md", "new note");
                    seed.add().addFilepattern(".").call();
                    seed.commit().setAuthor("Test", "test@example.invalid").setMessage("edit").call();
                    seed.push().setRemote(remote.toURI().toString()).call();
                }).isSuccess());
                inject(null, "", -1);
                org.eclipse.jgit.lib.ObjectId head = peer.getRepository().resolve("HEAD");
                assertFalse(cycle(project, p -> fail("Partial note reached Git")).isSuccess());
                assertNotNull(reopened().review());
                assertEquals("new note", readLocal("note.md"));
                assertEquals(head, peer.getRepository().resolve("HEAD"));
                assertEquals(head, seed.getRepository().resolve("HEAD"));
            }
        } finally {
            storage.deleteLocalDirectoryRecursively(context, SOURCE + "-remote");
            org.eclipse.jgit.util.FileUtils.delete(remote, org.eclipse.jgit.util.FileUtils.RECURSIVE
                    | org.eclipse.jgit.util.FileUtils.SKIP_MISSING);
        }
    }

    @Test public void interruptedCreationDoesNotReplaceNewLocalNote() throws Exception {
        inject(null, "", 0);
        ProjectModel project = fixtureProject();
        assertFalse(cycle(project, p -> writeLocal("new.md", "new note")).isSuccess());
        inject(null, "", -1);
        SyncCoordinator.Result retry = cycle(project, p -> assertEquals("new note", readLocal("new.md")));
        assertTrue(retry.isSuccess());
        assertFalse(SafExportJournal.pending(context, SOURCE));
        assertEquals("new note", readLocal("new.md"));
        assertEquals(1, requireRoot().listFiles().length);
    }

    private SafExportJournal reopened() throws IOException {
        return new SafExportJournal(context, SOURCE, treeUri,
                FileRegistry.loadRegistryFromFile(new File(context.getFilesDir(), SOURCE + ".json")));
    }

    private DocumentFile failMidWrite() throws Exception {
        writeLocal("note.md", "old");
        storage.copyToSaf(context, SOURCE, treeUri);
        inject(null, "", 3);
        assertFalse(cycle(fixtureProject(), p -> writeLocal("note.md", "new note")).isSuccess());
        inject(null, "", -1);
        DocumentFile file = requireRoot().findFile("note.md");
        assertNotNull(file);
        assertEquals("new", read(file));
        return file;
    }

    @Test public void keepFolderEditRequiresSeparateVerifiedCopyAndFreshDecision() throws Exception {
        DocumentFile note = failMidWrite();
        SafExportJournal.Review stale = reopened().review();
        assertNotNull(stale);
        write(note, "abc");
        DocumentFile backup = requireRoot().createFile("application/octet-stream", "backup.md");
        try {
            reopened().decide(stale, true, backup.getUri());
            fail("Accepted stale decision");
        } catch (SafRecoveryException expected) {
            assertEquals("abc", read(note));
            assertEquals("new note", readLocal("note.md"));
        }
        SafExportJournal.Review review = reopened().review();
        assertNotNull(review);
        assertFalse(cycle(fixtureProject(), p -> fail("Git reached before review")).isSuccess());
        assertEquals("abc", read(note));
        reopened().decide(review, true, backup.getUri());
        assertEquals("new note", read(backup));
        assertTrue(cycle(fixtureProject(), p -> assertEquals("abc", readLocal("note.md"))).isSuccess());
        assertEquals("abc", read(note));
        assertFalse(SafExportJournal.pending(context, SOURCE));
    }

    @Test public void keepGitVersionBacksUpExternalChangeAndDoesNotReplayAfterPromotion() throws Exception {
        DocumentFile note = failMidWrite();
        write(note, "user version");
        DocumentFile backup = requireRoot().createFile("application/octet-stream", "saved.md");
        SafExportJournal fresh = reopened();
        fresh.decide(fresh.review(), false, backup.getUri());
        assertEquals("user version", read(backup));
        assertEquals("user version", read(note));
        assertTrue(cycle(fixtureProject(), p -> assertEquals("new note", readLocal("note.md"))).isSuccess());
        assertEquals("new note", read(note));
        assertFalse(SafExportJournal.pending(context, SOURCE));
        write(note, "edited after registry commit");
        assertTrue(cycle(fixtureProject(), p -> assertEquals("edited after registry commit",
                readLocal("note.md"))).isSuccess());
        assertEquals("user version", read(backup));
    }

    @Test public void wrongTreeAndDamagedRecordLeaveBothSidesUntouched() throws Exception {
        DocumentFile note = failMidWrite();
        File dir = SafExportJournal.directory(context, SOURCE);
        assertTrue(dir.getCanonicalPath().startsWith(context.getNoBackupFilesDir().getCanonicalPath() + "/"));
        assertFalse(dir.getCanonicalPath().startsWith(localRoot().getCanonicalPath()));
        try {
            new SafExportJournal(context, SOURCE, DocumentsContract.buildTreeDocumentUri(
                    treeUri.getAuthority(), "different"), new FileRegistry());
            fail("Unexpected tree");
        } catch (SafRecoveryException expected) {
            assertTrue(SafExportJournal.pending(context, SOURCE));
        }
        Files.write(new File(dir, "pending").toPath(), "{".getBytes(StandardCharsets.UTF_8));
        assertFalse(cycle(fixtureProject(), p -> fail("Git ran with malformed journal")).isSuccess());
        assertEquals("new", read(note));
        assertEquals("new note", readLocal("note.md"));
        assertTrue(SafExportJournal.pending(context, SOURCE));
    }

    @Test public void noRecoverySpaceLeavesExistingDocumentUntouched() throws Exception {
        writeLocal("note.md", "original");
        storage.copyToSaf(context, SOURCE, treeUri);
        File reserved = SafExportJournal.directory(context, SOURCE);
        assertTrue(reserved.delete() || !reserved.exists());
        assertTrue(reserved.createNewFile());
        writeLocal("note.md", "changed locally");
        try {
            storage.copyToSaf(context, SOURCE, treeUri);
            fail("Export succeeded with unavailable staging storage");
        } catch (IOException expected) {
            assertEquals("original", read(requireRoot().findFile("note.md")));
        } finally {
            assertTrue(reserved.delete());
        }
    }

    @Test public void unfinishedExportLookupCannotCreateDuplicate() throws Exception {
        writeLocal("note.md", "provider file");
        inject("empty", "", -1);
        try {
            storage.copyToSaf(context, SOURCE, treeUri);
            fail("Export proceeded while loading");
        } catch (IOException expected) {
            assertFalse(new File(context.getFilesDir(), SOURCE + ".json").exists());
        }
        inject(null, "", -1);
        assertEquals(0, requireRoot().listFiles().length);
        assertEquals(1, storage.copyToSaf(context, SOURCE, treeUri));
        assertEquals(1, requireRoot().listFiles().length);
    }

    @Test public void promotedRegistrySurvivesDeathBeforeCleanupWithoutReplayingEdits() throws Exception {
        DocumentFile note = failMidWrite();
        // Simulate process death directly after the registry commit using the durable operation id.
        File state = new File(SafExportJournal.directory(context, SOURCE), "pending");
        String operation = com.google.gson.JsonParser.parseString(
                new String(Files.readAllBytes(state.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject().get("id").getAsString();
        File transfer = new File(context.getFilesDir(), SOURCE + ".json");
        FileRegistry registry = FileRegistry.loadRegistryFromFile(transfer);
        registry.exportId = operation;
        FileRegistry.saveRegistryToFile(registry, transfer);
        write(note, "updated after promotion");
        new FileStorageService().copyFromSaf(context, treeUri, SOURCE);
        assertEquals("updated after promotion", readLocal("note.md"));
        assertFalse(SafExportJournal.pending(context, SOURCE));
    }

    @Test public void verifiedFirstFileIsNotRewrittenWhenLaterFileFails() throws Exception {
        writeLocal("a.md", "old");
        writeLocal("z.md", "old");
        storage.copyToSaf(context, SOURCE, treeUri);
        File registry = new File(context.getFilesDir(), SOURCE + ".json");
        byte[] before = Files.readAllBytes(registry.toPath());
        writeLocal("a.md", "new note");
        writeLocal("z.md", "new note");
        try {
            storage.copyToSaf(context, SOURCE, treeUri, new FileStorageService.CopyToSafProgressListener() {
                public void onStart(int count) {}
                public void onProgress(int done, int count) {
                    if (done == 1) inject(null, "", 3);
                }
            });
            fail("Expected interruption");
        } catch (IOException expected) {
            assertArrayEquals(before, Files.readAllBytes(registry.toPath()));
        }
        inject(null, "", -1);
        DocumentFile first = requireRoot().findFile("a.md");
        DocumentFile second = requireRoot().findFile("z.md");
        assertEquals("new note", read(first));
        assertEquals("new", read(second));
        DocumentFile backup = requireRoot().createFile("application/octet-stream", "copy.md");
        SafExportJournal pending = reopened();
        pending.decide(pending.review(), false, backup.getUri());
        write(first, "later user edit");
        assertFalse(cycle(fixtureProject(), p -> fail("Import bypassed review")).isSuccess());
        assertEquals("later user edit", read(first));
        assertEquals("new", read(second));
        assertArrayEquals(before, Files.readAllBytes(registry.toPath()));
        assertEquals("new note", readLocal("z.md"));
    }

    @Test public void foregroundReviewCanBeCancelledWithoutAuthorizingAWrite() throws Exception {
        DocumentFile note = failMidWrite();
        ProjectModel project = fixtureProject();
        ProjectRepository repository = ProjectRepository.getInstance();
        repository.ensureProjectsLoaded(context);
        repository.addProject(context, project);
        Intent review = new Intent(context, SafRecoveryActivity.class)
                .putExtra(SafRecoveryActivity.PROJECT, SOURCE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (androidx.test.core.app.ActivityScenario<SafRecoveryActivity> scenario =
                     androidx.test.core.app.ActivityScenario.launch(review)) {
            androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withText(R.string.saf_keep_git))
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withText(android.R.string.cancel))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            assertEquals("new", read(note));
            assertEquals("new note", readLocal("note.md"));
            assertNotNull(reopened().review());
        } finally {
            repository.deleteProject(context, repository.getProjects().indexOf(project));
        }
    }

    @Test public void partialWriteIsClassifiedOnFirstFailureWithoutLeakingNames() throws Exception {
        writeLocal("private-note.md", "old");
        storage.copyToSaf(context, SOURCE, treeUri);
        inject(null, "", 3);
        ProjectModel project = fixtureProject();
        SyncCoordinator.Result result = cycle(project, p -> writeLocal("private-note.md", "new note"));
        assertFalse(result.isSuccess());
        assertEquals(SyncFailureCategory.SAF_RECOVERY, new SyncFailureClassifier()
                .classify(result.getError(), project));
        assertFalse(result.getError().toString().contains("private-note"));
        assertFalse(result.getError().toString().contains(treeUri.toString()));
        assertEquals(42, project.getLastSync());
    }

    @Test public void acknowledgedButDiscardedWriteCannotCommitOrLeakIntoImport() throws Exception {
        writeLocal("lost.md", "old");
        storage.copyToSaf(context, SOURCE, treeUri);
        File registry = new File(context.getFilesDir(), SOURCE + ".json");
        byte[] before = Files.readAllBytes(registry.toPath());
        ProjectModel project = fixtureProject();
        inject(null, "", -2);
        assertFalse(cycle(project, p -> writeLocal("lost.md", "new note")).isSuccess());
        assertEquals(42, project.getLastSync());
        assertArrayEquals(before, Files.readAllBytes(registry.toPath()));
        assertEquals("old", read(requireRoot().findFile("lost.md")));
        inject(null, "", -1);
        assertTrue(cycle(project, p -> assertEquals("new note", readLocal("lost.md"))).isSuccess());
        assertEquals("new note", read(requireRoot().findFile("lost.md")));
        assertFalse(SafExportJournal.pending(context, SOURCE));
    }

    @Test public void loadingScanDefersRecoveryWithoutMutatingEitherVersion() throws Exception {
        DocumentFile note = failMidWrite();
        byte[] state = Files.readAllBytes(new File(SafExportJournal.directory(context, SOURCE), "pending").toPath());
        inject("partial", "", -1);
        SyncCoordinator.Result attempt = cycle(fixtureProject(), p -> fail("Git accessed incomplete tree"));
        assertFalse(attempt.isSuccess());
        assertEquals(SyncFailureCategory.TRANSIENT, new SyncFailureClassifier().classify(attempt.getError()));
        assertArrayEquals(state, Files.readAllBytes(new File(SafExportJournal.directory(context, SOURCE), "pending").toPath()));
        inject(null, "", -1);
        assertEquals("new", read(note));
        assertEquals("new note", readLocal("note.md"));
        assertNotNull(reopened().review());
    }

    @Test public void sameNameAfterUncertainCreationRequiresIdentityReview() throws Exception {
        DocumentFile file = failMidWrite();
        File dir = SafExportJournal.directory(context, SOURCE);
        File[] entries = dir.listFiles((parent, name) -> name.endsWith(".json"));
        assertNotNull(entries);
        assertEquals(1, entries.length);
        // Model a crash after createFile but before the provider returned its ID.
        com.google.gson.JsonObject record = com.google.gson.JsonParser.parseString(
                new String(Files.readAllBytes(entries[0].toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        record.remove("document");
        record.remove("original");
        Files.write(entries[0].toPath(), record.toString().getBytes(StandardCharsets.UTF_8));
        assertFalse(cycle(fixtureProject(), p -> fail("Unconfirmed identity reached Git")).isSuccess());
        assertEquals(1, requireRoot().listFiles().length);
        assertEquals("new", read(file));
        SafExportJournal journal = reopened();
        SafExportJournal.Review review = journal.review();
        assertNotNull(review);
        DocumentFile backup = requireRoot().createFile("application/octet-stream", "external-copy.md");
        journal.decide(review, false, backup.getUri());
        assertTrue(cycle(fixtureProject(), p -> assertEquals("new note", readLocal("note.md"))).isSuccess());
        assertEquals("new", read(backup));
        assertEquals("new note", read(file));
    }

    @Test public void cloneRetryResumesPendingExportBeforeAnyNewClone() throws Exception {
        DocumentFile note = failMidWrite();
        ProjectModel project = fixtureProject();
        project.setStatus(ProjectModel.STATUS_CLONING_ERROR);
        // No network access is possible. The pending copy must survive clone retry.
        ProjectCloneRunner runner = new ProjectCloneRunner(context, new GitService(), new FileStorageService());
        CloneCoordinator.Result blocked = runner.clone(project, () -> {});
        assertTrue(blocked.getError() instanceof SafRecoveryException);
        assertEquals(SyncFailureCategory.SAF_RECOVERY, project.getSyncFailureCategory());
        assertEquals("new", read(note));
        assertEquals("new note", readLocal("note.md"));
        SafExportJournal journal = reopened();
        DocumentFile backup = requireRoot().createFile("application/octet-stream", "backup.md");
        journal.decide(journal.review(), false, backup.getUri());
        assertTrue(runner.clone(project, () -> {}).isSuccess());
        assertEquals("new note", read(note));
        assertEquals("new", read(backup));
        assertEquals(SyncFailureCategory.NONE, project.getSyncFailureCategory());
    }
}
