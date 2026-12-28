package me.maxistar.gitsy;

/** Runtime-only overall progress for an ordinary project synchronization. */
final class SyncProgress {
    interface Listener {
        void onProgress(SyncProgress progress);
    }

    static final Listener NONE = progress -> { };

    private final int overallPercent;

    SyncProgress(int overallPercent) {
        this.overallPercent = Math.max(0, Math.min(100, overallPercent));
    }

    int getOverallPercent() { return overallPercent; }
}
