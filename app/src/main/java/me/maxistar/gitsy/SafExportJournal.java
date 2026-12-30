package me.maxistar.gitsy;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.AtomicFile;

import androidx.documentfile.provider.DocumentFile;

import com.google.gson.Gson;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** One export per project, serialized by ProjectExecutionGate. All paths here are private. */
final class SafExportJournal {
    private static final Gson JSON = new Gson();
    private final Context context;
    private final File folder;
    private final File work;
    private final File registryFile;
    private final Uri tree;
    private final FileRegistry registry;
    private final Map<String, Entry> entries = new TreeMap<>();
    private final Set<String> visited = new HashSet<>();
    private Header header;

    private static final class Header {
        String id;
        String tree;
        String previous;
        String baseline;
    }

    private static final class Entry {
        String relative;
        String parent;
        String document;
        String original;
        String intended;
        String accepted;
        boolean keepProvider;
        boolean completed;
    }

    static File directory(Context context, String project) {
        return new File(new File(context.getNoBackupFilesDir(), "saf-export"),
                hashBytes(project.getBytes(StandardCharsets.UTF_8)));
    }

    static boolean pending(Context context, String project) {
        File dir = directory(context, project);
        return new File(dir, "pending").exists() || new File(dir, "pending.bak").exists();
    }

    SafExportJournal(Context context, String project, Uri tree, FileRegistry registry) throws IOException {
        this.context = context;
        this.folder = directory(context, project);
        this.registryFile = new File(context.getFilesDir(), project + ".json");
        this.work = new File(context.getFilesDir(), project);
        this.tree = tree;
        this.registry = registry;
        if (!pending(context, project)) return;
        header = read("pending", Header.class);
        if (header.id == null || !header.id.matches("[a-f0-9-]{36}")
                || !tree.toString().equals(header.tree)) throw new SafRecoveryException();
        if (header.id.equals(registry.exportId)) {
            cleanup();
            return;
        }
        if (!Objects.equals(header.baseline, registryFingerprint())
                || !Objects.equals(header.previous, registry.exportId)) throw new SafRecoveryException();
        File[] files = folder.listFiles();
        if (files == null) throw new SafRecoveryException();
        for (File file : files) {
            String name = file.getName();
            if (name.endsWith(".json.bak")) name = name.substring(0, name.length() - 4);
            if (!name.startsWith(header.id + "-") || !name.endsWith(".json")) continue;
            Entry entry = read(name, Entry.class);
            if (entry.relative == null || entry.parent == null || entry.intended == null
                    || entry.keepProvider && entry.accepted == null
                    || !name.equals(key(entry) + ".json")) throw new SafRecoveryException();
            if (entry.document != null && entry.original == null) throw new SafRecoveryException();
            entries.put(entry.relative, entry);
        }
    }

    boolean active() { return header != null; }

    private String registryFingerprint() throws IOException {
        return registryFile.exists() ? digest(registryFile) : "absent";
    }

    private void begin() throws IOException {
        if (active()) return;
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot reserve recovery storage");
        header = new Header();
        header.id = UUID.randomUUID().toString();
        header.previous = registry.exportId;
        header.baseline = registryFingerprint();
        header.tree = tree.toString();
        persist("pending", header);
    }

    private String key(Entry entry) {
        return header.id + "-" + hashBytes(entry.relative.getBytes(StandardCharsets.UTF_8));
    }

    private File snapshot(Entry entry, String suffix) {
        return new File(folder, key(entry) + suffix);
    }

    private void persist(String name, Object value) throws IOException {
        AtomicFile record = new AtomicFile(new File(folder, name));
        byte[] bytes = JSON.toJson(value).getBytes(StandardCharsets.UTF_8);
        FileOutputStream stream = record.startWrite();
        try {
            stream.write(bytes);
            stream.getFD().sync();
            record.finishWrite(stream);
        } catch (IOException | RuntimeException error) {
            record.failWrite(stream);
            throw new IOException("Cannot persist recovery state");
        }
        if (!Arrays.equals(record.readFully(), bytes)) throw new IOException("Recovery state not saved");
    }

    private <T> T read(String name, Class<T> type) throws IOException {
        try {
            byte[] data = new AtomicFile(new File(folder, name)).readFully();
            T result = JSON.fromJson(new String(data, StandardCharsets.UTF_8), type);
            if (result == null) throw new SafRecoveryException();
            return result;
        } catch (RuntimeException | IOException error) {
            throw new SafRecoveryException();
        }
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String encode(byte[] bytes) {
        return android.util.Base64.encodeToString(bytes,
                android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING | android.util.Base64.URL_SAFE);
    }

    private static String hashBytes(byte[] bytes) {
        return encode(sha256().digest(bytes));
    }

    static String digest(File file) throws IOException {
        return copy(new FileInputStream(file), null);
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream input = context.getContentResolver().openInputStream(uri);
        if (input == null) throw new IOException("Cannot verify document");
        return input;
    }

    private static String copy(InputStream input, File backup) throws IOException {
        MessageDigest hash = sha256();
        try (InputStream in = input;
             FileOutputStream out = backup == null ? null : new FileOutputStream(backup)) {
            byte[] buffer = new byte[32768];
            int n;
            while ((n = in.read(buffer)) != -1) {
                hash.update(buffer, 0, n);
                if (out != null) out.write(buffer, 0, n);
            }
            if (out != null) out.getFD().sync();
        }
        return encode(hash.digest());
    }

    private String relative(File file) throws IOException {
        String prefix = work.getCanonicalPath() + File.separator;
        String path = file.getCanonicalPath();
        if (!path.startsWith(prefix)) throw new SafRecoveryException();
        return path.substring(prefix.length());
    }

    private Uri child(Uri parent, String name) throws IOException {
        Uri found = null;
        for (SAFFileInfo file : FileUtils.listFilesInFolder(context, parent)) {
            if (!name.equals(file.getFileName())) continue;
            if (found != null || file.isDirectory()) throw new SafRecoveryException();
            found = file.getUri();
        }
        return found;
    }

    private Uri findByName(Entry entry) throws IOException {
        Uri parent = Uri.parse(entry.parent);
        if (!"content".equals(parent.getScheme()) || !tree.getAuthority().equals(parent.getAuthority())
                || !DocumentsContract.getTreeDocumentId(tree).equals(DocumentsContract.getTreeDocumentId(parent))) {
            throw new SafRecoveryException();
        }
        return child(parent, new File(entry.relative).getName());
    }

    private Uri locate(Entry entry) throws IOException {
        Uri uri = findByName(entry);
        if (uri == null) {
            if (entry.document != null) throw new SafRecoveryException();
        } else if (!uri.toString().equals(entry.document)) throw new SafRecoveryException();
        return uri;
    }

    private void verifyCopies(Entry entry) throws IOException {
        if (!entry.intended.equals(digest(snapshot(entry, ".out")))
                || entry.original != null && !entry.original.equals(digest(snapshot(entry, ".before")))) {
            throw new SafRecoveryException();
        }
    }

    private static boolean safe(Entry entry, String current) {
        if (entry.accepted != null) return current.equals(entry.accepted) || current.equals(entry.intended);
        return current.equals(entry.intended) || (!entry.completed && current.equals(entry.original));
    }

    private String inspect(Entry entry, Uri target) throws IOException {
        verifyCopies(entry);
        if (target == null) return null;
        String current = copy(open(target), null);
        if (!safe(entry, current)) throw new SafRecoveryException();
        return current;
    }

    static final class Review {
        final String relative;
        final String observed;
        final String intended;
        final String operation;
        final Uri target;

        Review(Entry entry, String current, String id, Uri target) {
            this.target = target;
            relative = entry.relative;
            observed = current;
            intended = entry.intended;
            operation = id;
        }
    }

    Review review() throws IOException {
        for (Entry entry : entries.values()) {
            verifyCopies(entry);
            Uri target = findByName(entry);
            if (target == null) {
                if (entry.document != null) throw new SafRecoveryException();
                continue;
            }
            String observed = copy(open(target), null);
            if (!target.toString().equals(entry.document) || !safe(entry, observed)) {
                return new Review(entry, observed, header.id, target);
            }
        }
        return null;
    }

    // Only a named, user-created document may receive the separate copy.
    // Recheck identity and bytes after the system picker has returned.
    void decide(Review review, boolean keepProvider, Uri copyUri) throws IOException {
        Entry entry = entries.get(review.relative);
        if (entry == null || !header.id.equals(review.operation)
                || !review.intended.equals(entry.intended)) throw new SafRecoveryException();
        verifyCopies(entry);
        Uri target = findByName(entry);
        if (!review.target.equals(target) || !review.observed.equals(copy(open(target), null))) throw new SafRecoveryException();
        if (target.equals(copyUri) || (target.getAuthority().equals(copyUri.getAuthority())
                && DocumentsContract.isDocumentUri(context, copyUri)
                && DocumentsContract.getDocumentId(target).equals(DocumentsContract.getDocumentId(copyUri)))) {
            throw new SafRecoveryException();
        }

        if (!"content".equals(copyUri.getScheme())) throw new SafRecoveryException();
        String backupDigest = keepProvider ? entry.intended : review.observed;
        try (InputStream in = keepProvider ? new FileInputStream(snapshot(entry, ".out")) : open(target);
             OutputStream out = context.getContentResolver().openOutputStream(copyUri, "wt")) {
            if (out == null) throw new IOException("Cannot save recovery copy");
            transfer(in, out);
        }
        Uri verified = findByName(entry);
        if (!backupDigest.equals(copy(open(copyUri), null)) || !review.target.equals(verified)
                || !review.observed.equals(copy(open(verified), null))) throw new SafRecoveryException();
        if (entry.original == null) {
            // Crash between createDocument and recording its ID: only explicit
            // review can establish that this same-name document may be used.
            entry.original = copy(open(target), snapshot(entry, ".before"));
            if (!review.observed.equals(entry.original)) throw new SafRecoveryException();
        }
        entry.document = review.target.toString();
        entry.accepted = review.observed;
        entry.keepProvider = keepProvider;
        persist(key(entry) + ".json", entry);
    }

    private static void transfer(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[32768];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    }

    void preflight() throws IOException {
        for (Entry entry : entries.values()) {
            File source = new File(work, entry.relative);
            if (!relative(source).equals(entry.relative) || !source.isFile()
                    || !entry.intended.equals(digest(source))) throw new SafRecoveryException();
            inspect(entry, locate(entry));
        }
    }

    boolean contains(File source) throws IOException {
        return active() && entries.containsKey(relative(source));
    }

    private Entry prepare(File source, Uri parent, FileInfoEntry info, boolean replacing)
            throws IOException {
        begin();
        Entry entry = new Entry();
        entry.relative = relative(source);
        entry.parent = parent.toString();
        entry.intended = copy(new FileInputStream(source), snapshot(entry, ".out"));
        Uri target = child(parent, source.getName());
        if (target != null) {
            entry.document = target.toString();
            entry.original = copy(open(target), snapshot(entry, ".before"));
            if ((!replacing && !entry.original.equals(entry.intended))
                    || (info.getDocumentID() != null
                    && !info.getDocumentID().equals(DocumentsContract.getDocumentId(target)))
                    || (info.contentDigest != null && !info.contentDigest.equals(entry.original))) {
                entry.completed = true;
            }
        } else if (replacing) {
            throw new SafRecoveryException();
        }
        persist(key(entry) + ".json", entry);
        entries.put(entry.relative, entry);
        return entry;
    }

    void export(File source, DocumentFile parent, FileInfoEntry info, boolean replacing)
            throws IOException {
        Entry entry = entries.get(relative(source));
        if (entry == null) entry = prepare(source, parent.getUri(), info, replacing);
        if (!entry.parent.equals(parent.getUri().toString())) throw new SafRecoveryException();
        Uri target = locate(entry);
        String current = inspect(entry, target);
        if (target == null) {
            DocumentFile created = parent.createFile("application/octet-stream", source.getName());
            if (created == null) throw new IOException("Cannot create document");
            target = created.getUri();
            entry.document = target.toString();
            entry.original = copy(open(target), snapshot(entry, ".before"));
            entry.completed = snapshot(entry, ".before").length() != 0;
            persist(key(entry) + ".json", entry);
            if (entry.completed) {
                throw new SafRecoveryException();
            }
            current = inspect(entry, locate(entry));
        }
        if (!entry.intended.equals(digest(source))) throw new SafRecoveryException();
        if (entry.keepProvider && !current.equals(entry.accepted)) throw new SafRecoveryException();
        if (!entry.keepProvider && !entry.intended.equals(current)) {
            if (!current.equals(copy(open(target), null))) throw new SafRecoveryException();
            writeAndVerify(entry, target);
        }
        if (!entry.intended.equals(digest(source))) throw new SafRecoveryException();
        DocumentFile file = DocumentFile.fromSingleUri(context, target);
        if (file == null) throw new SafRecoveryException();
        info.setDocumentID(DocumentsContract.getDocumentId(target));
        info.setLocalModificationTime(source.lastModified());
        info.setSize(source.length());
        info.setSafModificationTime(entry.keepProvider ? 0 : file.lastModified());
        info.importOnRetry = entry.keepProvider;
        info.contentDigest = entry.keepProvider ? entry.accepted : entry.intended;
        if (!entry.completed) {
            entry.completed = true;
            persist(key(entry) + ".json", entry);
        }
        visited.add(entry.relative);
    }

    private void writeAndVerify(Entry entry, Uri target) throws IOException {
        try {
            try (InputStream in = new FileInputStream(snapshot(entry, ".out"));
                 OutputStream out = context.getContentResolver().openOutputStream(target, "wt")) {
                if (out == null) throw new IOException("Cannot write document");
                transfer(in, out);
            }
            if (!entry.intended.equals(copy(open(target), null))) throw new SafRecoveryException();
        } catch (IOException | RuntimeException failure) {
            // Some providers truncate before failing to return a descriptor.
            // Classify a changed document now, without waiting for another sync.
            try {
                inspect(entry, target);
            } catch (SafRecoveryException conflict) {
                throw conflict;
            } catch (IOException | RuntimeException unavailable) {
                // Preserve the original access or transport classification.
            }
            throw failure;
        }
    }

    void promote() throws IOException {
        if (!active()) return;
        if (!header.baseline.equals(registryFingerprint())) throw new SafRecoveryException();
        if (!visited.containsAll(entries.keySet())) throw new SafRecoveryException();
        registry.exportId = header.id;
    }

    void cleanup() {
        if (header == null) return;
        new AtomicFile(new File(folder, "pending")).delete();
        File[] files = folder.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.getName().startsWith(header.id + "-")) file.delete();
            }
        }
        header = null;
        entries.clear();
    }
}
