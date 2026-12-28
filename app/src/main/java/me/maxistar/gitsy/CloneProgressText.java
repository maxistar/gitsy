package me.maxistar.gitsy;

import android.content.Context;

final class CloneProgressText {
    private CloneProgressText() { }

    static String stage(Context context, CloneProgress.Stage stage) {
        int resource = stage == CloneProgress.Stage.RECEIVING
                ? R.string.clone_progress_receiving
                : stage == CloneProgress.Stage.PREPARING
                ? R.string.clone_progress_preparing
                : R.string.clone_progress_exporting;
        return context.getString(resource);
    }

    static String row(Context context, CloneProgress progress) {
        return context.getString(R.string.project_clone_progress,
                stage(context, progress.getStage()), progress.getOverallPercent());
    }

    static String notification(Context context, CloneProgress progress) {
        return context.getString(R.string.clone_progress_notification,
                stage(context, progress.getStage()), progress.getOverallPercent());
    }
}
