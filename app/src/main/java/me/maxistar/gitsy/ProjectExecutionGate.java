package me.maxistar.gitsy;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class ProjectExecutionGate {
    interface Operation<T> { T run() throws Exception; }
    enum Source { MANUAL, WIDGET, SCHEDULED, RECOVERY, UNKNOWN }

    private static final class BatchLease {
        final Source source;
        volatile Set<String> projectIds;
        volatile boolean projectsKnown;
        BatchLease(Source source) { this.source = source; }
    }

    private final Map<String, Source> active = new ConcurrentHashMap<>();
    private final Map<String, BatchLease> batches = new ConcurrentHashMap<>();

    boolean tryAcquire(String projectId) {
        return tryAcquire(projectId, Source.UNKNOWN);
    }
    boolean tryAcquire(String projectId, Source source) {
        return tryAcquire(projectId, source, null);
    }
    synchronized boolean tryAcquire(String projectId, Source source, String owningBatchId) {
        if (hasOtherPendingOwner(projectId, owningBatchId)) return false;
        boolean acquired = active.putIfAbsent(projectId, source == null ? Source.UNKNOWN : source) == null;
        if (acquired) {
            EventBus.getInstance().post(new ProjectWorkChangedEvent());
        }
        return acquired;
    }
    void release(String projectId) {
        if (active.remove(projectId) != null) EventBus.getInstance().post(new ProjectWorkChangedEvent());
    }
    boolean isActive(String projectId) { return snapshot().owns(projectId); }
    boolean hasActiveOperations() { return !active.isEmpty() || !batches.isEmpty(); }

    synchronized void beginBatch(String batchId, Source source) {
        batches.putIfAbsent(batchId, new BatchLease(source == null ? Source.UNKNOWN : source));
        EventBus.getInstance().post(new ProjectWorkChangedEvent());
    }

    synchronized void setBatchProjects(String batchId, Collection<String> projectIds) {
        BatchLease lease = batches.get(batchId);
        if (lease == null) return;
        Set<String> snapshot = new HashSet<>();
        if (projectIds != null) for (String id : projectIds) if (id != null) snapshot.add(id);
        lease.projectIds = Collections.unmodifiableSet(snapshot);
        lease.projectsKnown = true;
        EventBus.getInstance().post(new ProjectWorkChangedEvent());
    }

    synchronized void finishBatch(String batchId) {
        if (batches.remove(batchId) != null) EventBus.getInstance().post(new ProjectWorkChangedEvent());
    }

    synchronized ProjectOperationSnapshot snapshot() {
        Map<String, Source> owned = new HashMap<>(active);
        boolean unscoped = false;
        for (BatchLease batch : batches.values()) {
            Set<String> ids = batch.projectIds;
            if (!batch.projectsKnown) unscoped = true;
            else for (String id : ids) owned.putIfAbsent(id, batch.source);
        }
        return new ProjectOperationSnapshot(owned, unscoped);
    }

    private boolean hasOtherPendingOwner(String projectId, String owningBatchId) {
        for (Map.Entry<String, BatchLease> entry : batches.entrySet()) {
            if (entry.getKey().equals(owningBatchId)) continue;
            BatchLease lease = entry.getValue();
            if (!lease.projectsKnown || lease.projectIds.contains(projectId)) return true;
        }
        return false;
    }

    <T> T runIfAvailable(String projectId, T unavailable, Operation<T> operation) throws Exception {
        if (!tryAcquire(projectId)) return unavailable;
        try { return operation.run(); }
        finally { release(projectId); }
    }
}
