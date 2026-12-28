package me.maxistar.gitsy;

import org.eclipse.jgit.lib.ProgressMonitor;

/** Maps sync phase boundaries and JGit pull/push callbacks into monotonic overall progress. */
final class SyncProgressTracker {
    private static final long REPORT_INTERVAL_MS = 150L;
    private final SyncProgress.Listener listener;
    private final long reportIntervalMs;
    private int overallPercent;
    private long lastReportedAt;

    SyncProgressTracker(SyncProgress.Listener listener) {
        this(listener, REPORT_INTERVAL_MS);
    }

    SyncProgressTracker(SyncProgress.Listener listener, long reportIntervalMs) {
        this.listener = listener == null ? SyncProgress.NONE : listener;
        this.reportIntervalMs = Math.max(0, reportIntervalMs);
    }

    void beginImport() { report(0, true); }
    void beginGit() { report(30, true); }
    void afterPull() { report(40, true); }
    void afterReconciliation() { report(50, true); }
    void afterPush() { report(60, true); }
    void beginExport() { report(60, true); }
    void complete() { report(100, true); }

    ProgressMonitor pullMonitor() { return new NetworkMonitor(30, 10); }
    ProgressMonitor pushMonitor() { return new NetworkMonitor(50, 10); }

    private void report(int percent, boolean force) {
        int next = Math.max(overallPercent, Math.min(100, percent));
        if (next == overallPercent && overallPercent != 0) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastReportedAt < reportIntervalMs) return;
        overallPercent = next;
        lastReportedAt = now;
        listener.onProgress(new SyncProgress(overallPercent));
    }

    private final class NetworkMonitor implements ProgressMonitor {
        private final int start;
        private final int span;
        private int taskCount = 1;
        private int completedTasks;
        private int taskTotal;
        private int taskCompleted;

        NetworkMonitor(int start, int span) {
            this.start = start;
            this.span = span;
        }

        @Override public void start(int totalTasks) {
            taskCount = Math.max(1, totalTasks);
        }

        @Override public void beginTask(String title, int totalWork) {
            taskTotal = totalWork;
            taskCompleted = 0;
            reportNetwork(false);
        }

        @Override public void update(int completed) {
            if (taskTotal <= 0 || taskTotal == ProgressMonitor.UNKNOWN) return;
            taskCompleted = Math.min(taskTotal, taskCompleted + Math.max(0, completed));
            reportNetwork(false);
        }

        @Override public void endTask() {
            completedTasks = Math.min(taskCount, completedTasks + 1);
            taskCompleted = 0;
            taskTotal = 0;
            reportNetwork(true);
        }

        @Override public boolean isCancelled() { return false; }

        private void reportNetwork(boolean force) {
            double operationProgress = completedTasks;
            if (taskTotal > 0 && taskTotal != ProgressMonitor.UNKNOWN) {
                operationProgress += Math.min(1.0, taskCompleted / (double) taskTotal);
            }
            int percent = start + (int) Math.floor(span * operationProgress / taskCount);
            report(Math.min(start + span, percent), force);
        }
    }
}
