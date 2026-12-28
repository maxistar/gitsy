package me.maxistar.gitsy;

import android.content.Context;

/** Production per-project widget path; batch owns its execution gate. */
final class WidgetProjectRunner {
    private final Context context;
    private final Runnable checkCancelled;
    private final CloneProgress.Listener cloneProgressListener;
    WidgetProjectRunner(Context context, Runnable checkCancelled) {
        this(context, checkCancelled, CloneProgress.NONE);
    }
    WidgetProjectRunner(Context context, Runnable checkCancelled,
                        CloneProgress.Listener cloneProgressListener) {
        this.context = context.getApplicationContext(); this.checkCancelled = checkCancelled;
        this.cloneProgressListener = cloneProgressListener;
    }
    WidgetSyncState.Item execute(ProjectModel project) {
        checkCancelled.run();
        int target = ManualSyncRequest.status(context.getFilesDir(), project);
        project.setStatus(target);
        Exception failure;
        GitService git = new GitService(45);
        FileStorageService storage = new FileStorageService();
        if (target == ProjectModel.STATUS_TO_CLONE) {
            failure = new ProjectCloneRunner(context, git, storage)
                    .clone(project, checkCancelled, cloneProgressListener).getError();
        } else {
            failure = new ProjectSyncRunner(context, storage, git, new SyncFailureClassifier())
                    .synchronize(project, phase -> checkCancelled.run()).getError();
        }
        WidgetSyncState.Item item = WidgetProjectOutcome.from(project, failure);
        ProjectRepository.getInstance().saveProjects(context);
        return item;
    }
}
