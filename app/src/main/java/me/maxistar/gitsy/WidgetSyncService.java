package me.maxistar.gitsy;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.*;
import androidx.core.app.NotificationCompat;
import java.util.ArrayList;
import java.util.List;

/** User-requested, non-sticky execution; never schedules a retry or opens an Activity. */
public final class WidgetSyncService extends Service {
    static final String RUN_ID = "widget_run_id";
    private static final String CHANNEL = "widget_sync";
    private static final int NOTICE = 401;
    private final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean active;
    static boolean isActive() { return active; }
    private volatile boolean cancelled;
    private Thread worker;
    private String runId;
    private WidgetSyncStore store;
    private PowerManager.WakeLock wakeLock;
    private final Runnable timeout = () -> { cancelled = true; stopSelf(); };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (worker != null) return START_NOT_STICKY;
        active = true;
        EventBus.getInstance().post(new ProjectWorkChangedEvent());
        runId = intent == null ? null : intent.getStringExtra(RUN_ID);
        store = new WidgetSyncStore(this);
        try {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL, getString(R.string.widget_sync_title), NotificationManager.IMPORTANCE_LOW));
            Notification notification = notification(getString(R.string.widget_sync_running));
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTICE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTICE, notification);
            if (runId == null || !store.isRunning(runId)) { stopSelf(); return START_NOT_STICKY; }
            wakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "gitsy:widget-sync");
            wakeLock.acquire(10 * 60 * 1000L);
            main.postDelayed(timeout, 10 * 60 * 1000L);
            worker = new Thread(this::runBatch, "gitsy-widget-sync");
            worker.start();
        } catch (Exception failure) {
            store.finish(runId, WidgetSyncState.Status.START_FAILED, System.currentTimeMillis());
            SyncAllWidgetProvider.updateAll(this); stopSelf();
        }
        return START_NOT_STICKY;
    }
    private Notification notification(String text) {
        return new NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(getString(R.string.widget_sync_title)).setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(SyncAllWidgetProvider.detailsIntent(this)).build();
    }
    @SuppressWarnings("deprecation")
    static boolean connected(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(CONNECTIVITY_SERVICE);
        NetworkInfo info = manager == null ? null : manager.getActiveNetworkInfo();
        return info != null && info.isConnected(); // No requirement for public internet validation.
    }
    private void runBatch() {
        try {
            ProjectRepository repository = ProjectRepository.getInstance();
            WidgetSyncBatch.Projects projects = new WidgetSyncBatch.Projects() {
                public List<String> load() {
                    repository.ensureProjectsLoaded(getApplicationContext());
                    List<String> ids = new ArrayList<>();
                    for (ProjectModel project : repository.getProjects()) ids.add(project.getFolderName());
                    return ids;
                }
                public ProjectModel find(String id) { return repository.findProject(id); }
            };
            new WidgetSyncBatch(store, ServiceLocator.getInstance().getProjectExecutionGate(), projects,
                    this::execute).run(runId, () -> connected(this), () -> cancelled, () -> {
                SyncAllWidgetProvider.updateAll(this);
                if (!cancelled) {
                    NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    manager.notify(NOTICE, notification(WidgetSyncText.status(this, store.read())));
                }
            });
        } finally { main.post(this::stopSelf); }
    }
    private WidgetSyncState.Item execute(ProjectModel project) throws Exception {
        return new WidgetProjectRunner(this, this::checkCancelled, progress -> main.post(() -> {
            if (cancelled) return;
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            manager.notify(NOTICE, cloneNotification(progress));
        })).execute(project);
    }

    private Notification cloneNotification(CloneProgress progress) {
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(getString(R.string.widget_sync_title))
                .setContentText(CloneProgressText.notification(this, progress))
                .setProgress(100, progress.getOverallPercent(), progress.isIndeterminate())
                .setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(SyncAllWidgetProvider.detailsIntent(this)).build();
    }
    private void checkCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new IllegalStateException("Widget run stopped");
    }
    @Override public void onTimeout(int startId, int fgsType) { timeout.run(); }
    @Override public void onTimeout(int startId) { timeout.run(); }
    @Override public void onDestroy() {
        cancelled = true;
        active = false;
        EventBus.getInstance().post(new ProjectWorkChangedEvent());
        main.removeCallbacks(timeout);
        if (worker != null) worker.interrupt();
        try {
            if (store != null) {
                store.finish(runId, WidgetSyncState.Status.INTERRUPTED, System.currentTimeMillis());
                SyncAllWidgetProvider.updateAll(this);
            }
        } finally {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            stopForeground(true); super.onDestroy();
        }
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
