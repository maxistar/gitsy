package me.maxistar.gitsy;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import android.util.Log;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Comparator;
import java.util.TreeMap;

public class FileStorageService {

    interface CopyToSafProgressListener {
        void onStart(int totalFiles);
        void onProgress(int processedFiles, int totalFiles);
    }

    public static final String TAG = "GitSyDebug";
    public static final int BUFFER_SIZE = 1024;

    private FileRegistry localRegistry;
    private SafExportJournal journal;

    public FileStorageService() {
    }

    public int copyToSaf(Context context, String sourceDirName, Uri treeUri) throws IOException {
        return copyToSaf(context, sourceDirName, treeUri, null);
    }

    public synchronized int copyToSaf(Context context, String sourceDirName, Uri treeUri,
                         CopyToSafProgressListener progressListener) throws IOException {
        CopyToSafResult result = new CopyToSafResult();
        result.progressListener = progressListener;
        String registryFilename = sourceDirName + ".json";
        loadRegistry(context, registryFilename);
        Log.d(TAG, "Move Files to SAF");

        journal = new SafExportJournal(context, sourceDirName, treeUri, localRegistry);
        journal.preflight();
        File sourceDir = new File(context.getFilesDir(), sourceDirName);
        result.totalExportFiles = countExportFiles(sourceDir);
        if (progressListener != null) progressListener.onStart(result.totalExportFiles);

        String documentId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                documentId
        );

        DocumentFile pickedDir = DocumentFile.fromTreeUri(context, childrenUri);
        if (pickedDir == null) {
            throw new SafAccessException(new IOException("Selected SAF directory is unavailable"));
        }

        transferChangesRecursivelyToSaf(context, sourceDir, pickedDir, localRegistry.rootEntry.getFiles(), result);
        journal.promote();
        saveLocalRegistry(context, registryFilename);
        if (journal.active()) {
            FileRegistry committed = FileRegistry.loadRegistryFromFile(new File(context.getFilesDir(), registryFilename));
            if (!localRegistry.exportId.equals(committed.exportId)) throw new IOException("Export not committed");
            journal.cleanup();
        }

        Log.d(TAG, "Stop Moving Files to SAF");
        return result.totalFilesNumber;
    }

    private static int countExportFiles(File directory) throws IOException {
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("Could not list local directory: " + directory);
        int count = 0;
        for (File child : children) {
            if (".git".equals(child.getName())) continue;
            if (child.isDirectory()) count += countExportFiles(child);
            else if (child.isFile()) count++;
        }
        return count;
    }

    public synchronized void copyFromSaf(Context context, Uri treeUri, String destinationDirName) throws IOException {
        String registryFilename = destinationDirName + ".json";
        loadRegistry(context, registryFilename);
        if (SafExportJournal.pending(context, destinationDirName)) {
            SafExportJournal pending = new SafExportJournal(context, destinationDirName, treeUri, localRegistry);
            if (pending.active()) {
                // Check the whole tree before replay. Import will scan again after the writes.
                scanDirectories(context, DocumentsContract.buildDocumentUriUsingTree(treeUri,
                        DocumentsContract.getTreeDocumentId(treeUri)), new HashMap<>());
                copyToSaf(context, destinationDirName, treeUri);
                loadRegistry(context, registryFilename);
            }
        }
        Log.d(TAG, "Move Files from SAF");
        File destinationDir = new File(context.getFilesDir(), destinationDirName);

        // Query parameters
        String documentId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                documentId
        );

        // Recursively copy files from SAF to internal storage
        Map<Uri, SAFFileInfo[]> listings = new HashMap<>();
        scanDirectories(context, childrenUri, listings);
        transferChangesRecursivelyFromSaf(context, listings, childrenUri, destinationDir, localRegistry.rootEntry.getFiles());
        saveLocalRegistry(context, registryFilename);

        Log.d(TAG, "Stop Moving Files from SAF");
    }

    public void deleteLocalDirectoryRecursively(Context context, String directoryName) {
        File directory = new File(context.getFilesDir(), directoryName);
        deleteDirectoryRecursively(directory);

        String registryFilename = directoryName + ".json";
        File registryFile = new File(context.getFilesDir(), registryFilename);
        registryFile.delete();
        deleteDirectoryRecursively(SafExportJournal.directory(context, directoryName));
    }

    private void loadRegistry(Context context, String registryFilename) throws IOException {
        Log.d(TAG, "load registry");
        File localDir = new File(context.getFilesDir(), registryFilename);
        localRegistry = FileRegistry.loadRegistryFromFile(localDir);
    }

    private void saveLocalRegistry(Context context, String registryFilename) throws IOException {
        File localDir = new File(context.getFilesDir(), registryFilename);
        FileRegistry.saveRegistryToFile(localRegistry, localDir);
    }

    private void transferChangesRecursivelyToSaf(Context context, File sourceDir, DocumentFile targetDir,
            TreeMap<String, FileInfoEntry> filesRegistryMap, CopyToSafResult result) throws IOException {

        File[] files = sourceDir.listFiles();
        if (files == null) throw new IOException("Could not list local directory: " + sourceDir);

        Arrays.sort(files, Comparator.comparing(File::getName));

        FileInfoEntry[] registry = filesRegistryMap.values().toArray(new FileInfoEntry[0]);

        int i = 0;
        int j = 0;

        while (i < registry.length || j < files.length) {
            if (i == registry.length) {
                // add a new file
                handleAddingToSaf(context, files[j], targetDir, filesRegistryMap, result);
                j++;
                continue;
            }
            if (j == files.length) {
                // remove file
                handleRemovingToSaf(context, registry[i].getName(), targetDir, filesRegistryMap);
                i++;
                continue;
            }
            if (!registry[i].getName().equals(files[j].getName())) {
                // to decide later add of remove
                if (registry[i].getName().compareTo(files[j].getName()) > 0) {
                    handleAddingToSaf(context, files[j], targetDir, filesRegistryMap, result);
                    j++;
                } else {
                    handleRemovingToSaf(context, registry[i].getName(), targetDir, filesRegistryMap);
                    i++;
                }

                continue;
            }
            // apply changes fo current file of directory if any
            handleChangesToSaf(context, files[j], targetDir, registry[i], result);
            j++;
            i++;
        }
    }

    private void handleChangesToSaf(Context context, File file, DocumentFile targetDir,
            FileInfoEntry fileInfo, CopyToSafResult result) throws IOException {
        String filename = fileInfo.getName();
        if (".git".equals(filename)) {
            return;
        }
        if (fileInfo.getType() == FileInfoEntry.NODE_FOLDER) {
            // Create a corresponding subdirectory in the target directory
            // Recursively copy files in this subdirectory
            Uri fileUri = DocumentsContract.buildDocumentUriUsingTree(
                    targetDir.getUri(),
                    fileInfo.getDocumentID());
            DocumentFile targetFile = DocumentFile.fromTreeUri(context, fileUri);
            // This entry was recorded as a directory in our transfer registry. Avoid
            // DocumentFile.exists()/isDirectory() here: both query the SAF provider,
            // and some providers return a null Cursor during a transient query failure.
            // Treating that as "unavailable" incorrectly turns a provider I/O issue
            // (for example while syncing .obsidian) into a folder-access failure.
            if (targetFile == null) {
                throw new IOException("Tracked SAF directory is unavailable: " + filename);
            }

            transferChangesRecursivelyToSaf(context, file, targetFile, fileInfo.getFiles(), result);
        } else if (file.isFile()) {
            result.totalFilesNumber++;
            if (!journal.contains(file) && isFileUnchanged(file, fileInfo)) {
                result.fileProcessed();
                return;
            }
            journal.export(file, targetDir, fileInfo, true);
            result.fileProcessed();
        }
    }

    private void handleRemovingToSaf(Context context, String filename, DocumentFile targetDir,
            TreeMap<String, FileInfoEntry> filesRegistryMap) throws IOException {
        DocumentFile targetFile = findSafChild(context, targetDir, filename);
        if (targetFile != null) {
            if (targetFile.isDirectory()) {
                scanDirectories(context, targetFile.getUri(), new HashMap<>());
                deleteDirectoryRecursively(context, targetFile);
            }
            else if (!targetFile.delete()) throw new IOException("Could not delete SAF document: " + filename);
        }
        filesRegistryMap.remove(filename);
    }

    private void handleAddingToSaf(Context context, File sourceFile, DocumentFile targetDir,
            TreeMap<String, FileInfoEntry> filesRegistryMap, CopyToSafResult result) throws IOException {
        String filename = sourceFile.getName();
        if (".git".equals(filename)) {
            return;
        }
        FileInfoEntry fileInfo;
        if (sourceFile.isDirectory()) {
            fileInfo = new FileInfoEntry(filename, FileInfoEntry.NODE_FOLDER);
            DocumentFile subDir = findSafChild(context, targetDir, filename);
            if (subDir == null) {
                try {
                    subDir = targetDir.createDirectory(filename);
                } catch (RuntimeException error) {
                    throw new IOException("Cannot create document directory", error);
                }
            }
            if (subDir == null || !subDir.isDirectory()) {
                throw new IOException("Could not create SAF directory: " + filename);
            }
            fileInfo.setDocumentID(DocumentsContract.getDocumentId(subDir.getUri()));
            transferChangesRecursivelyToSaf(context, sourceFile, subDir, fileInfo.getFiles(), result);
        } else {
            result.totalFilesNumber++;
            fileInfo = new FileInfoEntry(filename, FileInfoEntry.NODE_FILE);
            journal.export(sourceFile, targetDir, fileInfo, false);
            result.fileProcessed();
        }
        filesRegistryMap.put(filename, fileInfo);
    }

    private DocumentFile findSafChild(Context context, DocumentFile parent, String filename)
            throws IOException {
        for (SAFFileInfo child : FileUtils.listFilesInFolder(context, parent.getUri())) {
            if (filename.equals(child.getFileName())) {
                DocumentFile document = DocumentFile.fromSingleUri(context, child.getUri());
                if (document == null) throw new IOException("Could not resolve SAF document: " + filename);
                return document;
            }
        }
        return null;
    }


    private void scanDirectories(Context context, Uri directory, Map<Uri, SAFFileInfo[]> listings)
            throws IOException {
        if (listings.containsKey(directory)) throw new IOException("Repeated document directory");
        SAFFileInfo[] files = FileUtils.listFilesInFolder(context, directory).toArray(new SAFFileInfo[0]);
        java.util.Set<String> names = new java.util.HashSet<>();
        for (SAFFileInfo child : files) {
            if (!names.add(child.getFileName())) throw new IOException("Ambiguous document listing");
        }
        listings.put(directory, files);
        for (SAFFileInfo file : files) {
            if (file.isDirectory() && !".git".equals(file.getFileName())) {
                scanDirectories(context, file.getUri(), listings);
            }
        }
    }

    private void transferChangesRecursivelyFromSaf(Context context, Map<Uri, SAFFileInfo[]> listings,
            Uri sourceDir, File targetDir,
            TreeMap<String, FileInfoEntry> filesRegistryMap) throws IOException {

        SAFFileInfo[] files = listings.get(sourceDir);

        Arrays.sort(files, Comparator.comparing(SAFFileInfo::getFileName));

        FileInfoEntry[] registry = filesRegistryMap.values().toArray(new FileInfoEntry[0]);

        int i = 0;
        int j = 0;

        while (i < registry.length || j < files.length) {
            if (i == registry.length) {
                // add a new file
                handleAddingFromSaf(context, listings, files[j], targetDir, filesRegistryMap);
                j++;
                continue;
            }
            if (j == files.length) {
                // remove file
                handleRemovingFromSaf(registry[i].getName(), targetDir, filesRegistryMap);
                i++;
                continue;
            }
            if (!registry[i].getName().equals(files[j].getFileName())) {
                // to decide later add of remove
                if (registry[i].getName().compareTo(files[j].getFileName()) > 0) {
                    handleAddingFromSaf(context, listings, files[j], targetDir, filesRegistryMap);
                    j++;
                } else {
                    handleRemovingFromSaf(registry[i].getName(), targetDir, filesRegistryMap);
                    i++;
                }
                continue;
            }
            // apply changes fo current file of directory if any
            handleChangesFromSaf(context, listings, files[j], targetDir, registry[i]);
            j++;
            i++;
        }
    }

    private void handleAddingFromSaf(Context context, Map<Uri, SAFFileInfo[]> listings,
            SAFFileInfo file, File targetDir,
            TreeMap<String, FileInfoEntry> filesRegistryMap) throws IOException {
        String filename = file.getFileName();
        if (".git".equals(filename)) {
            return;
        }
        File targetFile = new File(targetDir, filename);
        FileInfoEntry fileInfo;
        if (file.isDirectory()) {
            fileInfo = new FileInfoEntry(filename, FileInfoEntry.NODE_FOLDER);
            if (!targetFile.isDirectory() && !targetFile.mkdirs()) {
                throw new IOException("Could not create local directory: " + targetFile);
            }
            transferChangesRecursivelyFromSaf(context, listings, file.getUri(), targetFile, fileInfo.getFiles());
        } else {
            fileInfo = new FileInfoEntry(filename, FileInfoEntry.NODE_FILE);
            copyFileFromSaf(context, file, targetFile, fileInfo);
        }
        filesRegistryMap.put(filename, fileInfo);
    }

    private void handleRemovingFromSaf(String filename, File targetDir,
            TreeMap<String, FileInfoEntry> filesRegistryMap) throws IOException {
        File targetFile = new File(targetDir, filename);
        deleteLocalPath(targetFile);
        filesRegistryMap.remove(filename);
    }

    private void handleChangesFromSaf(Context context, Map<Uri, SAFFileInfo[]> listings,
            SAFFileInfo file, File targetDir,
            FileInfoEntry fileInfo) throws IOException {
        String filename = fileInfo.getName();
        if (".git".equals(filename)) {
            return;
        }
        File targetFile = new File(targetDir, filename);
        if (fileInfo.getType() == FileInfoEntry.NODE_FOLDER) {
            // Create a corresponding subdirectory in the target directory
            transferChangesRecursivelyFromSaf(context, listings, file.getUri(), targetFile, fileInfo.getFiles());
        } else if (file.isFile()) {
            if (isFileUnchanged(file, fileInfo)) {
                // Capture a baseline for transfer registries created by older releases.
                if (fileInfo.contentDigest == null && targetFile.isFile()) {
                    fileInfo.contentDigest = SafExportJournal.digest(targetFile);
                }
                return;
            }
            // Copy the file to the target directory
            copyFileFromSaf(context, file, targetFile, fileInfo);
        }
    }

    private boolean isFileUnchanged(SAFFileInfo sourceFile, FileInfoEntry targetFile) {
        if (targetFile.importOnRetry) return false;
        if (sourceFile.getSize() != targetFile.getSize()) {
            return false;
        }
        // SAF doesn't provide a direct last-modified timestamp, so rely on metadata
        long sourceLastModified = sourceFile.getModificationTime();
        long targetLastModified = targetFile.getSafModificationTime();

        if (sourceLastModified == 0 || targetLastModified == 0) {
            return false; // Treat as changed if timestamps are unavailable
        }

        // If the source file's modification time is greater, the file has changed
        return sourceLastModified == targetLastModified;
    }

    private boolean isFileUnchanged(File sourceFile, FileInfoEntry targetFile) {
        if (sourceFile.length() != targetFile.getSize()) {
            return false;
        }
        long sourceLastModified = sourceFile.lastModified();
        long targetLastModified = targetFile.getLocalModificationTime();
        if (sourceLastModified == 0 || targetLastModified == 0) {
            return false; // Treat as changed if timestamps are unavailable
        }

        // If the source file's modification time is greater, the file has changed
        return sourceLastModified == targetLastModified;
    }

    private void copyFileFromSaf(Context context, SAFFileInfo sourceFile, File targetFile,
            FileInfoEntry fileInfo) throws IOException {
        File parent = targetFile.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) {
            throw new IOException("Could not create local directory for: " + targetFile);
        }
        AtomicFile atomicTarget = new AtomicFile(targetFile);
        FileOutputStream out = null;
        try {
            out = atomicTarget.startWrite();
            try (InputStream input = context.getContentResolver().openInputStream(sourceFile.getUri())) {
                if (input == null) throw new IOException("Cannot open SAF input stream");
                byte[] buffer = new byte[BUFFER_SIZE];
                int len;
                while ((len = input.read(buffer)) != -1) out.write(buffer, 0, len);
            }
            out.getFD().sync();
            atomicTarget.finishWrite(out);
            out = null;
        } catch (IOException | RuntimeException error) {
            if (out != null) atomicTarget.failWrite(out);
            if (error instanceof IOException) throw (IOException) error;
            throw new IOException("Could not copy SAF document: " + sourceFile.getFileName(), error);
        }
        fileInfo.setDocumentID(DocumentsContract.getDocumentId(sourceFile.getUri()));
        fileInfo.contentDigest = SafExportJournal.digest(targetFile);
        fileInfo.importOnRetry = false;
        fileInfo.setSafModificationTime(sourceFile.getModificationTime());
        fileInfo.setLocalModificationTime(targetFile.lastModified());
        fileInfo.setSize(targetFile.length());
    }

    private void deleteLocalPath(File target) throws IOException {
        if (!target.exists()) return;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children == null) throw new IOException("Could not list local directory: " + target);
            for (File child : children) deleteLocalPath(child);
        }
        if (!target.delete()) throw new IOException("Could not delete local path: " + target);
    }

    private boolean deleteDirectoryRecursively(File directory) {
        if (directory != null && directory.isDirectory()) {
            File[] files = directory.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (!deleteDirectoryRecursively(file)) {
                        return false;
                    }
                }
            }
        }
        return directory != null && directory.delete();
    }

    private void deleteDirectoryRecursively(Context context, DocumentFile directory) throws IOException {
        if (directory == null) throw new IOException("SAF directory is unavailable");
        if (directory.isDirectory()) {
            for (SAFFileInfo child : FileUtils.listFilesInFolder(context, directory.getUri())) {
                DocumentFile document = DocumentFile.fromSingleUri(context, child.getUri());
                if (document == null) throw new IOException("Could not resolve SAF document: " + child.getFileName());
                if (child.isDirectory()) deleteDirectoryRecursively(context, document);
                else if (!document.delete()) throw new IOException("Could not delete SAF document: " + child.getFileName());
            }
        }
        if (!directory.delete()) throw new IOException("Could not delete SAF document: " + directory.getName());
    }

    static class CopyToSafResult {
        int totalFilesNumber = 0;
        int totalExportFiles;
        int processedExportFiles;
        CopyToSafProgressListener progressListener;

        void fileProcessed() {
            processedExportFiles++;
            if (progressListener != null)
                progressListener.onProgress(processedExportFiles, totalExportFiles);
        }
    }
}
