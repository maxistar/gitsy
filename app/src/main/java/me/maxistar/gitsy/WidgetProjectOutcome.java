package me.maxistar.gitsy;

final class WidgetProjectOutcome {
    static WidgetSyncState.Item from(ProjectModel project, Exception failure) {
        SyncFailureCategory category = failure == null ? SyncFailureCategory.NONE
                : new SyncFailureClassifier().classify(failure, project);
        project.setSyncFailureCategory(category);
        if (failure == null) return new WidgetSyncState.Item(project.getFolderName(), WidgetSyncState.Outcome.SUCCESS, "none");
        String reason = category.getSerializedValue();
        for (Throwable error = failure; error != null; error = error.getCause()) {
            if (error instanceof SshHostTrustRequiredException) { reason = "ssh_unknown"; break; }
            if (error instanceof SshHostKeyChangedException) { reason = "ssh_changed"; break; }
            if (error instanceof SshIdentityAccessException) { reason = "ssh_identity"; break; }
        }
        return new WidgetSyncState.Item(project.getFolderName(), category.requiresAttention()
                ? WidgetSyncState.Outcome.ATTENTION : WidgetSyncState.Outcome.FAILED, reason);
    }
}
