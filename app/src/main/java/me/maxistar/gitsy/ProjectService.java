package me.maxistar.gitsy;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import java.util.List;
import java.util.ArrayList;
import java.util.UUID;

public class ProjectService extends Service {
    private static final int NOTIFICATION_ID = 100;
    private NotificationManager notificationManager;
    private Notification.Builder notificationBuilder;

    FileStorageService fileStorageService;

    GitService gitService;

    public static boolean started = false;


    @Override
    public void onCreate() {
        super.onCreate();
        fileStorageService = new FileStorageService();
        gitService = new GitService();
        notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        createNotificationChannel();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel("service_channel",
                    getString(R.string.foreground_service_channel),
                    NotificationManager.IMPORTANCE_DEFAULT);
            notificationManager.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Toast.makeText(getApplicationContext(), "Service Started", Toast.LENGTH_LONG).show();
        startForeground(NOTIFICATION_ID, getNotification(getString(R.string.starting_service)));
        ServiceLocator.getInstance().getWakeLockService().acquireLock(getApplicationContext());
        // Perform long-running task in a background thread and update notification text
        performTaskAndUpdateNotification();
        return START_STICKY;
    }

    private Notification getNotification(String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationBuilder = new Notification.Builder(this, "service_channel")
                    .setContentTitle(getString(R.string.foreground_service_title))
                    .setContentText(text)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setOngoing(true);
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            notificationBuilder.setChannelId("service_channel");
        }

        return notificationBuilder.build();
    }

    private void performTaskAndUpdateNotification() {
        started = true;
        ProjectExecutionGate gate = ServiceLocator.getInstance().getProjectExecutionGate();
        String batchId = UUID.randomUUID().toString();
        gate.beginBatch(batchId, ProjectExecutionGate.Source.MANUAL);
        EventBus.getInstance().post(new ProjectWorkChangedEvent());
        new Thread(() -> {
            try {
                ProjectRepository repository = ProjectRepository.getInstance();
                List<ProjectModel> projects = repository.getProjects();
                List<String> queued = new ArrayList<>();
                for (ProjectModel project : projects) {
                    if (project.getStatus() == ProjectModel.STATUS_TO_CLONE
                            || project.getStatus() == ProjectModel.STATUS_TO_SYNC) {
                        queued.add(project.getFolderName());
                    }
                }
                gate.setBatchProjects(batchId, queued);

                for (ProjectModel project : projects) {
                    if (!gate.tryAcquire(project.getFolderName(), ProjectExecutionGate.Source.MANUAL, batchId)) continue;
                    try {
                        if (project.getStatus() == ProjectModel.STATUS_TO_CLONE) cloneProject(project);
                        if (project.getStatus() == ProjectModel.STATUS_TO_SYNC) syncProject(project);
                    } finally {
                        gate.release(project.getFolderName());
                    }
                }
            } finally {
                stopSelf();
                ServiceLocator.getInstance().getWakeLockService().releaseLock();
                started = false;
                gate.finishBatch(batchId);
                EventBus.getInstance().post(new ProjectWorkChangedEvent());
            }
        }).start();
    }

    private void syncProject(ProjectModel project) {
        ProjectSyncRunner.Result result = new ProjectSyncRunner(getApplicationContext())
                .synchronize(project, phase -> {
                    if (phase == ProjectSyncRunner.Phase.IMPORT) updateNotification("Copy changes to git");
                    else if (phase == ProjectSyncRunner.Phase.GIT) updateNotification("Synchronization");
                    else updateNotification("Copy changes to local folder");
                });
        if (!result.isSuccess()) {
            Exception error = result.getError();
            if (postSshAttention(project, error, ProjectModel.STATUS_TO_SYNC)) return;
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    int message = error instanceof SafRecoveryException
                            ? R.string.saf_review_needed : R.string.scheduled_sync_failure_attention;
                    Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private void cloneProject(ProjectModel project) {
        CloneCoordinator.Result result = new ProjectCloneRunner(getApplicationContext(), gitService,
                fileStorageService).clone(project,
                () -> updateNotification(getString(R.string.widget_sync_running)),
                progress -> updateCloneNotification(progress));
        if (!result.isSuccess()) {
            Exception e = result.getError();
            if (postSshAttention(project, e, ProjectModel.STATUS_TO_CLONE)) return;

            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    int message = e instanceof SafRecoveryException ? R.string.saf_review_needed
                            : e instanceof HttpsCloneException
                            && ((HttpsCloneException) e).getCategory()
                            == CloneFailureCategory.AUTHENTICATION
                            ? R.string.https_clone_authentication_error
                            : R.string.clone_failed_sanitized;
                    Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private boolean postSshAttention(ProjectModel project, Exception error, int retryStatus) {
        if (error instanceof SshHostTrustRequiredException) {
            ServiceLocator.getInstance().publishSshAttention(SshOperationAttentionEvent.trust(project,
                    ((SshHostTrustRequiredException) error).getRequest(), retryStatus));
            return true;
        }
        if (error instanceof SshHostKeyChangedException) {
            ServiceLocator.getInstance().publishSshAttention(
                    SshOperationAttentionEvent.changed(project, retryStatus));
            return true;
        }
        if (error instanceof SshIdentityAccessException) {
            ServiceLocator.getInstance().publishSshAttention(
                    SshOperationAttentionEvent.missing(project, retryStatus));
            return true;
        }
        return false;
    }

    @SuppressLint("NotificationPermission") // Foreground-service notifications remain visible in Task Manager when notification permission is denied.
    private void updateNotification(String text) {
        notificationBuilder.setContentText(text);
        notificationBuilder.setProgress(0, 0, false);
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
    }

    @SuppressLint("NotificationPermission")
    private void updateCloneNotification(CloneProgress progress) {
        notificationBuilder.setContentText(CloneProgressText.notification(this, progress));
        notificationBuilder.setProgress(100, progress.getOverallPercent(), progress.isIndeterminate());
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
