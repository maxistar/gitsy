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
        return new CloneCoordinator(current -> {
            progress.run(); git.cloneRepository(context, current);
        }, current -> {
            progress.run();
            try { return storage.copyToSaf(context, current.getFolderName(), Uri.parse(current.getFolderUri())); }
            catch (RuntimeException error) { throw new SafAccessException(error); }
        }, System::currentTimeMillis, current -> {
            ProjectRepository.getInstance().saveProjects(context);
            EventBus.getInstance().post(new UpdateListEvent("project state changed"));
        }).clone(project);
    }
}
