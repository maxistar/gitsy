package me.maxistar.gitsy;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

public class GitService {
    public static final String TAG = "GitSyDebug";
    private final int networkTimeout;
    private final String deviceName;
    public GitService() { this(0); }
    GitService(int networkTimeout) { this(networkTimeout, Build.MODEL); }
    GitService(int networkTimeout, String deviceName) {
        this.networkTimeout = networkTimeout;
        this.deviceName = deviceName;
    }

    public void cloneRepository(Context context, ProjectModel project) throws Exception {
        cloneRepository(context, project, null);
    }

    void cloneRepository(Context context, ProjectModel project, ProgressMonitor monitor) throws Exception {
        Log.d(TAG, "Start Clone Repo");
        cloneRepositoryInRoot(context.getFilesDir(), project,
                ServiceLocator.getInstance().getTransportAuthenticationFactory(context), monitor);
        Log.d(TAG, "Stop Clone Repo");
    }

    void cloneRepositoryInRoot(File filesRoot, ProjectModel project,
                         ProjectTransportAuthenticationFactory authenticationFactory) throws Exception {
        cloneRepositoryInRoot(filesRoot, project, authenticationFactory, null);
    }

    void cloneRepositoryInRoot(File filesRoot, ProjectModel project,
                         ProjectTransportAuthenticationFactory authenticationFactory,
                         ProgressMonitor monitor) throws Exception {
        CloneWorkspace workspace = new CloneWorkspace(filesRoot, project.getFolderName());
        File staging = null;
        try {
            staging = workspace.begin(UUID.randomUUID().toString());
            cloneRepository(staging, project, authenticationFactory, monitor);
            workspace.promote(staging);
            staging = null;
        } catch (Exception error) {
            if (staging != null) {
                try { workspace.discard(staging); }
                catch (Exception cleanup) { error.addSuppressed(cleanup); }
            }
            if (project.getAuthenticationType() == ProjectAuthenticationType.HTTPS
                    && !(error instanceof HttpsCloneException)) {
                throw new HttpsCloneException(
                        new HttpsCloneFailureTranslator().translate(error), error);
            }
            throw error;
        }
    }

    public void syncRepository(Context context, ProjectModel project) throws Exception {
        syncRepository(new File(context.getFilesDir(), project.getFolderName()), project,
                ServiceLocator.getInstance().getTransportAuthenticationFactory(context), null, CommitIdentity.load(context));
    }

    void syncRepository(Context context, ProjectModel project, SyncProgressTracker progress)
            throws Exception {
        syncRepository(new File(context.getFilesDir(), project.getFolderName()), project,
                ServiceLocator.getInstance().getTransportAuthenticationFactory(context), progress, CommitIdentity.load(context));
    }

    void cloneRepository(File target, ProjectModel project,
                         ProjectTransportAuthenticationFactory authenticationFactory) throws Exception {
        cloneRepository(target, project, authenticationFactory, null);
    }

    void cloneRepository(File target, ProjectModel project,
                         ProjectTransportAuthenticationFactory authenticationFactory,
                         ProgressMonitor monitor) throws Exception {
        SshConnectionResolution ssh = resolveSsh(project);
        String uri = ssh == null ? project.getRepoUrl() : ssh.getCanonicalUri().toString();
        try (GitTransportAuthentication authentication = ssh == null
                ? authenticationFactory.create(project, operationId(project, "clone"))
                : authenticationFactory.create(project, operationId(project, "clone"), ssh)) {
            try {
                org.eclipse.jgit.api.CloneCommand command = Git.cloneRepository().setURI(uri)
                        .setDirectory(target).setTimeout(networkTimeout);
                if (monitor != null) command.setProgressMonitor(monitor);
                authentication.apply(command).call();
            } catch (Exception error) {
                authentication.rethrowHostFailure();
                throw error;
            }
        }
    }

    void syncRepository(File workingDirectory, ProjectModel project,
                        ProjectTransportAuthenticationFactory authenticationFactory) throws Exception {
        syncRepository(workingDirectory, project, authenticationFactory, null);
    }

    void syncRepository(File workingDirectory, ProjectModel project,
                        ProjectTransportAuthenticationFactory authenticationFactory,
                        SyncProgressTracker progress) throws Exception {
        syncRepository(workingDirectory, project, authenticationFactory, progress, CommitIdentity.FALLBACK);
    }

    private void syncRepository(File workingDirectory, ProjectModel project,
                        ProjectTransportAuthenticationFactory authenticationFactory,
                        SyncProgressTracker progress, CommitIdentity identity) throws Exception {
        SshConnectionResolution ssh = resolveSsh(project);
        boolean oauth = project.getAuthenticationType() == ProjectAuthenticationType.OAUTH;
        try (GitTransportAuthentication authentication = ssh == null
                ? authenticationFactory.create(project, operationId(project, "sync"))
                : authenticationFactory.create(project, operationId(project, "sync"), ssh);
             Git git = Git.open(workingDirectory)) {
            configureIdentity(git, identity);
            commitChanges(git);
            try {
                org.eclipse.jgit.api.PullCommand command = git.pull().setRebase(false).setTimeout(networkTimeout);
                if (oauth) command.setRemote(oauthRemote(git, project));
                if (progress != null) command.setProgressMonitor(progress.pullMonitor());
                authentication.apply(command).call();
            } catch (Exception error) {
                authentication.rethrowHostFailure();
                throw error;
            }
            if (progress != null) progress.afterPull();

            commitChanges(git);
            if (progress != null) progress.afterReconciliation();
            try {
                org.eclipse.jgit.api.PushCommand command = git.push().setTimeout(networkTimeout);
                if (progress != null) command.setProgressMonitor(progress.pushMonitor());
                if (oauth) {
                    command.setRemote(oauthRemote(git, project));
                    try (GitTransportAuthentication pushAuth = authenticationFactory.create(
                            project, operationId(project, "push"))) {
                        for (org.eclipse.jgit.transport.PushResult result : pushAuth.apply(command).call()) {
                            for (org.eclipse.jgit.transport.RemoteRefUpdate update : result.getRemoteUpdates()) {
                                switch (update.getStatus()) {
                                    case OK:
                                    case UP_TO_DATE:
                                        break;
                                    default:
                                        throw new OAuthClient.RepositoryDenied();
                                }
                            }
                        }
                    }
                } else {
                    authentication.apply(command).call();
                }
            } catch (Exception error) {
                authentication.rethrowHostFailure();
                throw error;
            }
            if (progress != null) progress.afterPush();
        }
    }

    /** Compatibility helpers retained for local-file HTTPS regression fixtures. */
    void cloneRepository(File target, String url, String user, String password) throws GitAPIException {
        Git.cloneRepository().setURI(url).setDirectory(target)
                .setCredentialsProvider(new UsernamePasswordCredentialsProvider(user, password)).call();
    }
    void syncRepository(File directory, String user, String password) throws IOException, GitAPIException {
        syncRepository(directory, user, password, CommitIdentity.FALLBACK);
    }
    void syncRepository(File directory, String user, String password, CommitIdentity identity)
            throws IOException, GitAPIException {
        try (Git git = Git.open(directory)) {
            configureIdentity(git, identity);
            commitChanges(git);
            git.pull().setRebase(false).setTimeout(networkTimeout)
                    .setCredentialsProvider(new UsernamePasswordCredentialsProvider(user, password)).call();
            commitChanges(git);
            git.push().setCredentialsProvider(new UsernamePasswordCredentialsProvider(user, password)).call();
        }
    }

    /** Pull creates merge commits itself, so the identity has to live in the repository config. */
    private static void configureIdentity(Git git, CommitIdentity identity) throws IOException {
        org.eclipse.jgit.lib.StoredConfig config = git.getRepository().getConfig();
        config.setString("user", null, "name", identity.name());
        config.setString("user", null, "email", identity.email());
        config.save();
    }

    /** Commits every addition, modification and deletion, or a resolved merge. Never empty. */
    private void commitChanges(Git git) throws IOException, GitAPIException {
        org.eclipse.jgit.api.Status status = git.status().call();
        int conflicts = status.getConflicting().size();
        boolean dirty = !status.getUncommittedChanges().isEmpty() || !status.getUntracked().isEmpty();
        if (dirty) {
            // The first add covers new files, the update pass covers deletions.
            git.add().addFilepattern(".").call();
            git.add().addFilepattern(".").setUpdate(true).call();
            status = git.status().call();
        }
        boolean staged = !status.getAdded().isEmpty() || !status.getChanged().isEmpty()
                || !status.getRemoved().isEmpty();
        boolean merging = git.getRepository().getRepositoryState()
                == org.eclipse.jgit.lib.RepositoryState.MERGING_RESOLVED;
        if (staged || merging) {
            git.commit().setMessage(commitMessage(status, conflicts, merging)).call();
        }
    }

    private String commitMessage(org.eclipse.jgit.api.Status status, int conflicts, boolean merging) {
        String summary;
        if (conflicts > 0) {
            summary = "merge with conflicts in " + conflicts + (conflicts == 1 ? " file" : " files");
        } else if (merging) {
            summary = "merge";
        } else {
            java.util.List<String> parts = new java.util.ArrayList<>();
            if (!status.getAdded().isEmpty()) parts.add(status.getAdded().size() + " added");
            if (!status.getChanged().isEmpty()) parts.add(status.getChanged().size() + " changed");
            if (!status.getRemoved().isEmpty()) parts.add(status.getRemoved().size() + " deleted");
            summary = String.join(", ", parts);
        }
        String device = deviceName == null || deviceName.trim().isEmpty()
                ? "" : " (" + deviceName.trim() + ")";
        return "GitSy: " + summary + device;
    }

    static String oauthRemote(Git git, ProjectModel project) throws IOException {
        // JGit pull resolves remote.<name>.url before opening the transport.
        String remote = org.eclipse.jgit.lib.Constants.DEFAULT_REMOTE_NAME;
        org.eclipse.jgit.lib.StoredConfig config = git.getRepository().getConfig();
        String[] urls = config.getStringList("remote", remote, "url");
        String[] pushUrls = config.getStringList("remote", remote, "pushurl");
        if (urls.length != 1 || !urls[0].equals(project.getRepoUrl())
                || pushUrls.length != 0 && (pushUrls.length != 1 || !pushUrls[0].equals(urls[0]))) {
            throw new OAuthClient.RepositoryDenied();
        }
        return remote;
    }

    static SshConnectionResolution resolveSsh(ProjectModel project) throws Exception {
        return project.getAuthenticationType() == ProjectAuthenticationType.SSH_KEY
                ? SshRepositoryUri.resolve(project.getRepoUrl(), project.getUserName(),
                project.getSshPort()) : null;
    }
    private static String operationId(ProjectModel project, String action) {
        return project.getFolderName() + ":" + action + ":" + UUID.randomUUID();
    }
}
