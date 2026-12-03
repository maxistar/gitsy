package me.maxistar.gitsy;

import java.io.File;

final class ManualSyncRequest {
    static int status(File filesDirectory, ProjectModel project) {
        return new File(new File(filesDirectory, project.getFolderName()), ".git").isDirectory()
                ? ProjectModel.STATUS_TO_SYNC : ProjectModel.STATUS_TO_CLONE;
    }
}
