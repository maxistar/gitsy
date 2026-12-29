package me.maxistar.gitsy;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Immutable runtime ownership view used to distinguish live work from stale project status. */
final class ProjectOperationSnapshot {
    private final Map<String, ProjectExecutionGate.Source> owners;
    private final boolean unscopedBatchActive;

    ProjectOperationSnapshot(Map<String, ProjectExecutionGate.Source> owners, boolean unscopedBatchActive) {
        this.owners = Collections.unmodifiableMap(new HashMap<>(owners));
        this.unscopedBatchActive = unscopedBatchActive;
    }

    boolean owns(String projectId) {
        return unscopedBatchActive || owners.containsKey(projectId);
    }

    Set<String> projectIds() { return owners.keySet(); }
    ProjectExecutionGate.Source sourceOf(String projectId) { return owners.get(projectId); }
    boolean hasUnscopedBatch() { return unscopedBatchActive; }

    ProjectOperationSnapshot merge(ProjectOperationSnapshot other) {
        Map<String, ProjectExecutionGate.Source> merged = new HashMap<>(owners);
        if (other != null) for (String id : other.projectIds())
            merged.putIfAbsent(id, other.sourceOf(id));
        return new ProjectOperationSnapshot(merged,
                unscopedBatchActive || (other != null && other.unscopedBatchActive));
    }
}
