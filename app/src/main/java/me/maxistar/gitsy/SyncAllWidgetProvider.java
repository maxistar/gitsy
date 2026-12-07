package me.maxistar.gitsy;

import android.app.PendingIntent;
import android.app.ActivityOptions;
import android.appwidget.*;
import android.content.*;
import android.os.Build;
import android.os.Bundle;
import android.widget.RemoteViews;
import androidx.core.content.ContextCompat;

public final class SyncAllWidgetProvider extends AppWidgetProvider {
    static final String SYNC = "me.maxistar.gitsy.WIDGET_SYNC_ALL";
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_LOCALE_CHANGED.equals(intent.getAction())) { updateAll(context); return; }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) { updateAll(context); return; }
        if (!SYNC.equals(intent.getAction())) { super.onReceive(context, intent); return; }
        requestRendered(context, intent.getStringExtra(RENDERED_RUN), () -> WidgetSyncService.connected(context), command ->
                ContextCompat.startForegroundService(context, command));
    }
    interface Launcher { void launch(Intent command); }
    static void request(Context context, java.util.function.BooleanSupplier connected, Launcher launcher) {
        request(context, connected, launcher, null, false);
    }
    private static boolean request(Context context, java.util.function.BooleanSupplier connected, Launcher launcher, String renderedRun, boolean validateRendered) {
        if (WidgetSyncService.isActive()) { updateAll(context); return false; }
        WidgetSyncStore store = new WidgetSyncStore(context);
        String id = validateRendered ? store.beginRendered(System.currentTimeMillis(), renderedRun) : store.begin(System.currentTimeMillis());
        if (id == null) { updateAll(context); return false; }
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
        return true;
    }
    static final String RENDERED_RUN = "rendered_run_id";
    static PendingIntent syncIntent(Context context, int widgetId, WidgetSyncState state) {
        Intent command = new Intent(context, SyncAllWidgetProvider.class).setAction(SYNC)
                .setData(android.net.Uri.parse("gitsy-widget://sync/" + widgetId + "/" + state.runId))
                .putExtra(RENDERED_RUN, state.runId);
        return PendingIntent.getBroadcast(context, widgetId, command,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static PendingIntent detailsIntent(Context context) { return detailsIntent(context, -1); }
    static PendingIntent detailsIntent(Context context, int widgetId) {
        Intent details = new Intent(context, WidgetSyncDetailsActivity.class)
                .setData(android.net.Uri.parse("gitsy-widget://details/" + widgetId));
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        ActivityOptions options = detailsActivityOptions();
        return options == null
                ? PendingIntent.getActivity(context, widgetId, details, flags)
                : PendingIntent.getActivity(context, widgetId, details, flags, options.toBundle());
    }
    @SuppressWarnings("deprecation")
    static ActivityOptions detailsActivityOptions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null;
        ActivityOptions options = ActivityOptions.makeBasic();
        options.setPendingIntentCreatorBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        return options;
    }
    static boolean requestRendered(Context context, String renderedRun, java.util.function.BooleanSupplier connected, Launcher launcher) {
        return request(context, connected, launcher, renderedRun, true);
    }
    static RemoteViews views(Context context, WidgetSyncState state) {
        return WidgetSyncPresentation.layout(context, state, -1, true);
    }
    static RemoteViews viewsForSize(Context context, WidgetSyncState state, int id, float width, float height) {
        float needed = WidgetSyncPresentation.height(context, state, width);
        return WidgetSyncPresentation.layout(context, state, id, WidgetActionPolicy.expanded(width, height, needed));
    }
    static RemoteViews responsiveViews(Context context, WidgetSyncState state, int id, Bundle options) {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            java.util.ArrayList<android.util.SizeF> sizes = options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES);
            if (sizes != null && !sizes.isEmpty()) {
                java.util.Map<android.util.SizeF, RemoteViews> mapping = new java.util.LinkedHashMap<>();
                mapping.put(new android.util.SizeF(48, 48), WidgetSyncPresentation.layout(context, state, id, false));
                for (int width : new int[]{180, 240, 320, 420})
                    mapping.put(new android.util.SizeF(width, WidgetSyncPresentation.height(context, state, width)),
                            WidgetSyncPresentation.layout(context, state, id, true));
                return new RemoteViews(mapping);
            }
        }
        int minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 48);
        int minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 48);
        int maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minW);
        int maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minH);
        return new RemoteViews(viewsForSize(context, state, id, maxW, minH), viewsForSize(context, state, id, minW, maxH));
    }
    static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, SyncAllWidgetProvider.class));
        if (ids.length == 0) return;
        WidgetSyncState state = new WidgetSyncStore(context).read();
        for (int id : ids) manager.updateAppWidget(id, responsiveViews(context, state, id, manager.getAppWidgetOptions(id)));
    }
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) { updateAll(context); }
    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) { updateAll(context); }
    @Override public void onRestored(Context context, int[] oldIds, int[] newIds) { updateAll(context); }
}
