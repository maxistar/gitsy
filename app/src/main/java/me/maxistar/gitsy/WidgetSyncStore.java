package me.maxistar.gitsy;

import android.content.Context;
import android.util.AtomicFile;
import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class WidgetSyncStore {
    interface Backend { String read() throws IOException; void write(String value) throws IOException; }
    private static final Object LOCK = new Object();
    private static final String PROCESS = UUID.randomUUID().toString();
    private final Backend backend;
    private final String owner;
    private final Gson gson = new Gson();
    private final WidgetResultFeedback feedback;
    WidgetSyncStore(Backend backend, String owner) { this(backend, owner, null); }
    WidgetSyncStore(Backend backend, String owner, WidgetResultFeedback feedback) {
        this.backend = backend; this.owner = owner; this.feedback = feedback;
    }
    WidgetSyncStore(Context context) {
        this(new Disk(new File(context.getNoBackupFilesDir(), "widget-sync.json")), PROCESS, WidgetToastFeedback.get(context));
    }
    WidgetSyncState read() {
        synchronized (LOCK) {
            WidgetSyncState value;
            try {
                String json = backend.read();
                value = json == null ? new WidgetSyncState() : gson.fromJson(json, WidgetSyncState.class);
                if (value == null || value.status == null || value.items == null || value.projectIds == null
                        || value.owner == null || value.runId == null || value.projectIds.contains(null))
                    throw new IllegalStateException("Invalid widget state");
                for (WidgetSyncState.Item item : value.items)
                    if (item == null || item.projectId == null || item.outcome == null)
                        throw new IllegalStateException("Invalid widget result");
            } catch (Exception invalid) {
                value = new WidgetSyncState(); value.status = WidgetSyncState.Status.INTERRUPTED;
            }
            if (value.status == WidgetSyncState.Status.RUNNING && !owner.equals(value.owner)) {
                value.status = WidgetSyncState.Status.INTERRUPTED;
                value.finishedAt = System.currentTimeMillis(); save(value);
            }
            return value;
        }
    }
    String begin(long now) { return begin(now, null, false); }
    String beginRendered(long now, String renderedRun) { return begin(now, renderedRun, true); }
    private String begin(long now, String renderedRun, boolean validateRendered) {
        synchronized (LOCK) {
            WidgetSyncState old = read();
            if (validateRendered && !WidgetActionPolicy.accepts(old, renderedRun)) return null;
            if (old.status == WidgetSyncState.Status.RUNNING) return null;
            WidgetSyncState next = new WidgetSyncState();
            next.lastSuccess = old.lastSuccess;
            next.runId = UUID.randomUUID().toString(); next.owner = owner;
            next.startedAt = now; next.status = WidgetSyncState.Status.RUNNING;
            save(next);
            if (feedback != null) feedback.accepted(next.runId);
            return next.runId;
        }
    }
    boolean isRunning(String runId) {
        synchronized (LOCK) { return owns(read(), runId); }
    }
    void projects(String runId, List<String> ids) {
        synchronized (LOCK) {
            WidgetSyncState value = read();
            if (!owns(value, runId)) return;
            value.projectIds = new ArrayList<>(ids); save(value);
        }
    }
    void record(String runId, WidgetSyncState.Item item) {
        synchronized (LOCK) {
            WidgetSyncState value = read();
            if (!owns(value, runId) || !value.projectIds.contains(item.projectId)) return;
            for (WidgetSyncState.Item old : value.items) if (old.projectId.equals(item.projectId)) return;
            value.items.add(item); save(value);
        }
    }
    void finish(String runId, WidgetSyncState.Status terminal, long now) {
        synchronized (LOCK) {
            WidgetSyncState value = read();
            if (!owns(value, runId)) return;
            if (terminal == null) value.finish(now);
            else { value.status = terminal; value.finishedAt = now; }
            save(value);
            if (feedback != null) feedback.completed(value);
        }
    }
    private boolean owns(WidgetSyncState value, String runId) {
        return value.status == WidgetSyncState.Status.RUNNING && value.runId.equals(runId)
                && owner.equals(value.owner);
    }
    private void save(WidgetSyncState value) {
        try { backend.write(gson.toJson(value)); }
        catch (IOException error) { throw new IllegalStateException("Cannot save widget status"); }
    }
    private static final class Disk implements Backend {
        private final AtomicFile file;
        Disk(File path) { file = new AtomicFile(path); }
        public String read() throws IOException {
            if (!file.getBaseFile().exists() && !new File(file.getBaseFile()+".bak").exists()) return null;
            return new String(file.readFully(), StandardCharsets.UTF_8);
        }
        public void write(String value) throws IOException {
            FileOutputStream output = file.startWrite();
            try { output.write(value.getBytes(StandardCharsets.UTF_8)); file.finishWrite(output); }
            catch (IOException error) { file.failWrite(output); throw error; }
        }
    }
}
