package me.maxistar.gitsy;

import android.content.Context;
import android.net.Uri;

/** Shared manual/widget clone, including staging recovery and SAF export. Caller owns the project gate. */
final class ProjectCloneRunner {
    private final Context context;
    private final GitService git;
    private final FileStorageService storage;
    ProjectCloneRunner(Context context, GitService git, FileStorageService storage) {
        this.context = context.getApplicationContext(); this.git = git; this.storage = storage;
    }
    CloneCoordinator.Result clone(ProjectModel project, Runnable progress) {
        return clone(project, progress, CloneProgress.NONE);
    }

    CloneCoordinator.Result clone(ProjectModel project, Runnable progress,
                                  CloneProgress.Listener progressListener) {
        CloneProgressTracker tracker = new CloneProgressTracker(value -> {
            project.setCloneProgress(value);
            if (progressListener != null) progressListener.onProgress(value);
            EventBus.getInstance().post(new ProjectProgressEvent());
        });
        return new CloneCoordinator(current -> {
            progress.run();
            // The promoted work tree is the source of a pending export. Never replace
            // it with a new clone while the export phase below reconciles the previous attempt.
            if (SafExportJournal.pending(context, current.getFolderName())) {
                return;
            }
            tracker.beginClone();
            git.cloneRepository(context, current, tracker);
        }, current -> {
            progress.run();
            try {
                int files = storage.copyToSaf(context, current.getFolderName(), Uri.parse(current.getFolderUri()),
                        new FileStorageService.CopyToSafProgressListener() {
                            @Override public void onStart(int totalFiles) { tracker.beginExport(totalFiles); }
                            @Override public void onProgress(int processedFiles, int totalFiles) {
                                tracker.updateExport(processedFiles);
                            }
                        });
                tracker.complete();
                return files;
            }
            catch (Exception error) { throw SafAccessException.wrapIfAccessFailure(error); }
        }, System::currentTimeMillis, current -> {
            ProjectRepository.getInstance().saveProjects(context);
            EventBus.getInstance().post(new UpdateListEvent("project state changed"));
        }).clone(project);
    }
}
