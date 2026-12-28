package me.maxistar.gitsy;

/** Runtime-only progress for an initial clone. */
final class CloneProgress {
    enum Stage { RECEIVING, PREPARING, EXPORTING }

    interface Listener {
        void onProgress(CloneProgress progress);
    }

    static final Listener NONE = progress -> { };

    private final Stage stage;
    private final int overallPercent;
    private final boolean indeterminate;

    CloneProgress(Stage stage, int overallPercent, boolean indeterminate) {
        this.stage = stage;
        this.overallPercent = Math.max(0, Math.min(100, overallPercent));
        this.indeterminate = indeterminate;
    }

    Stage getStage() { return stage; }
    int getOverallPercent() { return overallPercent; }
    boolean isIndeterminate() { return indeterminate; }
}
