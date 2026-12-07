package me.maxistar.gitsy;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class ProjectExecutionGate {
    interface Operation<T> { T run() throws Exception; }

    private final Set<String> active = ConcurrentHashMap.newKeySet();

    boolean tryAcquire(String projectId) {
        boolean acquired = active.add(projectId);
        if (acquired) EventBus.getInstance().post(new ProjectWorkChangedEvent());
        return acquired;
    }
    void release(String projectId) {
        if (active.remove(projectId)) EventBus.getInstance().post(new ProjectWorkChangedEvent());
    }
    boolean isActive(String projectId) { return active.contains(projectId); }
    boolean hasActiveOperations() { return !active.isEmpty(); }

    <T> T runIfAvailable(String projectId, T unavailable, Operation<T> operation) throws Exception {
        if (!tryAcquire(projectId)) return unavailable;
        try { return operation.run(); }
        finally { release(projectId); }
    }
}
