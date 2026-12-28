package me.maxistar.gitsy;

import org.eclipse.jgit.lib.ProgressMonitor;

/** Maps JGit and SAF callbacks into a monotonic, equally weighted three-stage progress value. */
final class CloneProgressTracker implements ProgressMonitor {
    private static final int STAGE_COUNT = 3;
    private static final int UNKNOWN = ProgressMonitor.UNKNOWN;

    private final CloneProgress.Listener listener;
    private CloneProgress.Stage stage = CloneProgress.Stage.RECEIVING;
    private int stagePercent;
    private int overallPercent;
    private int taskTotal;
    private int taskCompleted;
    private int taskOffset;
    private int taskSpan = 100;
    private int exportTotal;
    private int exportCompleted;
    private boolean indeterminate = true;
    private boolean lastIndeterminate = true;
    private long lastReportedAt;
    private int lastReportedPercent = -1;
    private CloneProgress.Stage lastReportedStage;

    CloneProgressTracker(CloneProgress.Listener listener) {
        this.listener = listener == null ? CloneProgress.NONE : listener;
    }

    void beginClone() {
        stage = CloneProgress.Stage.RECEIVING;
        stagePercent = 0;
        overallPercent = 0;
        indeterminate = true;
        report(true);
    }

    @Override public void start(int totalTasks) { }

    @Override public void beginTask(String title, int totalWork) {
        String normalized = title == null ? "" : title.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("receiv") || normalized.contains("fetch")
                || normalized.contains("counting object")) {
            setStage(CloneProgress.Stage.RECEIVING);
            taskOffset = 0;
            taskSpan = 100;
        } else {
            setStage(CloneProgress.Stage.PREPARING);
            if (normalized.contains("resolv")) {
                taskOffset = 0;
                taskSpan = 50;
            } else if (normalized.contains("check out") || normalized.contains("checkout")
                    || normalized.contains("checking out")) {
                taskOffset = 50;
                taskSpan = 50;
            } else {
                taskOffset = stagePercent;
                taskSpan = Math.max(0, 100 - taskOffset);
            }
        }
        taskTotal = totalWork;
        taskCompleted = 0;
        indeterminate = totalWork <= 0 || totalWork == UNKNOWN;
        if (!indeterminate) stagePercent = Math.max(stagePercent, taskOffset);
        report(true);
    }

    @Override public void update(int completed) {
        if (taskTotal <= 0 || taskTotal == UNKNOWN) return;
        taskCompleted = Math.min(taskTotal, taskCompleted + Math.max(0, completed));
        int local = taskOffset + (int) Math.floor(taskSpan * (taskCompleted / (double) taskTotal));
        stagePercent = Math.max(stagePercent, Math.min(100, local));
        indeterminate = false;
        report(false);
    }

    @Override public void endTask() {
        if (taskTotal > 0 && taskTotal != UNKNOWN) {
            stagePercent = Math.max(stagePercent, Math.min(100, taskOffset + taskSpan));
            indeterminate = false;
        }
        report(true);
    }

    @Override public boolean isCancelled() { return false; }

    void beginExport(int totalFiles) {
        setStage(CloneProgress.Stage.EXPORTING);
        exportTotal = Math.max(0, totalFiles);
        exportCompleted = 0;
        stagePercent = 0;
        indeterminate = exportTotal == 0;
        report(true);
    }

    void updateExport(int completedFiles) {
        if (exportTotal <= 0) return;
        exportCompleted = Math.min(exportTotal, Math.max(exportCompleted, completedFiles));
        stagePercent = Math.max(stagePercent,
                (int) Math.floor(100 * (exportCompleted / (double) exportTotal)));
        indeterminate = false;
        report(false);
    }

    void complete() {
        stage = CloneProgress.Stage.EXPORTING;
        stagePercent = 100;
        overallPercent = 100;
        indeterminate = false;
        listener.onProgress(new CloneProgress(stage, 100, false));
    }

    private void setStage(CloneProgress.Stage next) {
        if (next.ordinal() > stage.ordinal()) {
            stage = next;
            stagePercent = 0;
        } else if (next != stage) {
            return;
        }
    }

    private void report(boolean force) {
        int stageIndex = stage.ordinal();
        int calculated = (stageIndex * 100) / STAGE_COUNT
                + (int) Math.floor(stagePercent / (double) STAGE_COUNT);
        calculated = Math.min(99, Math.max(overallPercent, calculated));
        overallPercent = calculated;
        long now = System.currentTimeMillis();
        boolean changed = calculated != lastReportedPercent || stage != lastReportedStage
                || indeterminate != lastIndeterminate;
        if (!changed) return;
        boolean stateChanged = stage != lastReportedStage || indeterminate != lastIndeterminate;
        if (!force && !stateChanged && now - lastReportedAt < 150L) return;
        lastReportedAt = now;
        lastReportedPercent = calculated;
        lastReportedStage = stage;
        lastIndeterminate = indeterminate;
        listener.onProgress(new CloneProgress(stage, calculated, indeterminate));
    }
}
