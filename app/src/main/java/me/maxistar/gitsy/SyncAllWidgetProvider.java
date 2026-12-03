package me.maxistar.gitsy;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.os.Bundle;
import android.widget.RemoteViews;
import androidx.core.content.ContextCompat;

public final class SyncAllWidgetProvider extends AppWidgetProvider {
    static final String SYNC = "me.maxistar.gitsy.WIDGET_SYNC_ALL";
    @Override public void onReceive(Context context, Intent intent) {
        if (!SYNC.equals(intent.getAction())) { super.onReceive(context, intent); return; }
        request(context, () -> WidgetSyncService.connected(context), command ->
                ContextCompat.startForegroundService(context, command));
    }
    interface Launcher { void launch(Intent command); }
    static void request(Context context, java.util.function.BooleanSupplier connected, Launcher launcher) {
        if (WidgetSyncService.isActive()) { updateAll(context); return; }
        WidgetSyncStore store = new WidgetSyncStore(context);
        String id = store.begin(System.currentTimeMillis());
        if (id == null) { updateAll(context); return; }
        try {
            // Offline requests never start a service and never alter project execution statuses.
            if (!connected.getAsBoolean()) {
                ProjectRepository repository = ProjectRepository.getInstance();
                repository.ensureProjectsLoaded(context);
                store.finish(id, repository.getProjects().isEmpty() ? WidgetSyncState.Status.EMPTY
                        : WidgetSyncState.Status.OFFLINE, System.currentTimeMillis());
            }
            else launcher.launch(new Intent(context, WidgetSyncService.class).putExtra(WidgetSyncService.RUN_ID, id));
        } catch (Exception failure) {
            store.finish(id, WidgetSyncState.Status.START_FAILED, System.currentTimeMillis());
        }
        updateAll(context);
    }
    static PendingIntent syncIntent(Context context) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, SyncAllWidgetProvider.class)
                .setAction(SYNC), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static PendingIntent detailsIntent(Context context) {
        return PendingIntent.getActivity(context, 1, new Intent(context, WidgetSyncDetailsActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static RemoteViews views(Context context, WidgetSyncState state) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_sync_all);
        views.setTextViewText(R.id.widget_sync_action, context.getString(state.status == WidgetSyncState.Status.RUNNING
                ? R.string.widget_sync_running : R.string.widget_sync_action));
        views.setTextViewText(R.id.widget_sync_status, WidgetSyncText.status(context, state) + "\n"
                + WidgetSyncText.lastSuccess(context, state));
        views.setContentDescription(R.id.widget_sync_action, context.getString(R.string.widget_sync_action));
        views.setContentDescription(R.id.widget_sync_status, context.getString(R.string.widget_sync_details) + ": "
                + WidgetSyncText.status(context, state) + ". " + WidgetSyncText.lastSuccess(context, state));
        views.setOnClickPendingIntent(R.id.widget_sync_action, syncIntent(context));
        views.setOnClickPendingIntent(R.id.widget_sync_status, detailsIntent(context));
        return views;
    }
    static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, SyncAllWidgetProvider.class));
        if (ids.length > 0) manager.updateAppWidget(ids, views(context, new WidgetSyncStore(context).read()));
    }
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) { updateAll(context); }
    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) { updateAll(context); }
    @Override public void onRestored(Context context, int[] oldIds, int[] newIds) { updateAll(context); }
}
