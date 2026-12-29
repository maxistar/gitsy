package me.maxistar.gitsy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** One explicit batch, with injectable execution for deterministic policy/concurrency tests. */
final class WidgetSyncBatch {
    interface Projects { List<String> load(); ProjectModel find(String id); }
    interface Execute { WidgetSyncState.Item run(ProjectModel project) throws Exception; }
    private final WidgetSyncStore store;
    private final ProjectExecutionGate gate;
    private final Projects projects;
    private final Execute execute;
    WidgetSyncBatch(WidgetSyncStore store, ProjectExecutionGate gate, Projects projects, Execute execute) {
        this.store = store; this.gate = gate; this.projects = projects; this.execute = execute;
    }
    void run(String runId, BooleanSupplier connected, BooleanSupplier cancelled, Runnable changed) {
        gate.beginBatch(runId, ProjectExecutionGate.Source.WIDGET);
        try {
            List<String> ids = new ArrayList<>(projects.load());
            gate.setBatchProjects(runId, ids);
            store.projects(runId, ids); changed.run();
            if (!ids.isEmpty() && !connected.getAsBoolean()) {
                store.finish(runId, WidgetSyncState.Status.OFFLINE, System.currentTimeMillis()); return;
            }
            for (String id : ids) {
                if (cancelled.getAsBoolean() || !store.isRunning(runId)) return;
                WidgetSyncState.Item item;
                if (!gate.tryAcquire(id, ProjectExecutionGate.Source.WIDGET, runId))
                    item = new WidgetSyncState.Item(id, WidgetSyncState.Outcome.SKIPPED, "busy");
                else try {
                    ProjectModel project = projects.find(id);
                    item = project == null ? new WidgetSyncState.Item(id, WidgetSyncState.Outcome.SKIPPED, "removed")
                            : execute.run(project);
                } finally { gate.release(id); }
                store.record(runId, item); changed.run();
            }
            store.finish(runId, null, System.currentTimeMillis());
        } catch (Exception failure) {
            store.finish(runId, WidgetSyncState.Status.INTERRUPTED, System.currentTimeMillis());
        } finally {
            if (store.isRunning(runId)) store.finish(runId, WidgetSyncState.Status.INTERRUPTED, System.currentTimeMillis());
            gate.finishBatch(runId);
            changed.run();
        }
    }
}
