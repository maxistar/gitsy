package me.maxistar.gitsy;

import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

final class WidgetSyncPresentation {
    static String primaryText(Context context, WidgetSyncState state) {
        switch (WidgetActionPolicy.action(state.status)) {
            case DETAILS: return context.getString(R.string.widget_sync_details);
            case NONE: return context.getString(R.string.widget_sync_running);
            default: return context.getString(R.string.widget_sync_action);
        }
    }
    static String expandedText(Context context, WidgetSyncState state) {
        return primaryText(context, state) + "\n" + WidgetSyncText.status(context, state)
                + "\n" + WidgetSyncText.lastSuccess(context, state);
    }
    static float height(Context context, WidgetSyncState state, float widthDp) {
        float density = context.getResources().getDisplayMetrics().density;
        // Measure the actual TextView: fallback-font line metrics and nonlinear font scaling
        // differ from a plain StaticLayout on recent Android releases.
        android.widget.TextView text = android.view.LayoutInflater.from(context)
                .inflate(R.layout.widget_sync_all, null).findViewById(R.id.widget_sync_status);
        text.setText(expandedText(context, state));
        int width = Math.max(1, (int) ((widthDp - 64) * density));
        text.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return Math.max(64, (float) Math.ceil(text.getMeasuredHeight() / density) + 20);
    }
    static RemoteViews layout(Context context, WidgetSyncState state, int widgetId, boolean expanded) {
        RemoteViews views = new RemoteViews(context.getPackageName(), expanded ? R.layout.widget_sync_all : R.layout.widget_sync_compact);
        WidgetActionPolicy.Action action = WidgetActionPolicy.action(state.status);
        boolean running = state.status == WidgetSyncState.Status.RUNNING;
        boolean success = state.status == WidgetSyncState.Status.SUCCESS;
        boolean problem = action == WidgetActionPolicy.Action.DETAILS
                || state.status == WidgetSyncState.Status.OFFLINE;
        views.setViewVisibility(R.id.widget_sync_icon, running ? View.INVISIBLE : View.VISIBLE);
        views.setViewVisibility(R.id.widget_sync_progress, running ? View.VISIBLE : View.GONE);
        views.setViewVisibility(R.id.widget_sync_badge, running || success || problem ? View.VISIBLE : View.GONE);
        views.setImageViewResource(R.id.widget_sync_badge, running ? R.drawable.ic_widget_running : success ? R.drawable.ic_widget_check : R.drawable.ic_widget_problem);
        views.setBoolean(R.id.widget_sync_action, "setEnabled", !running);
        String description = primaryText(context, state) + ". " + WidgetSyncText.status(context, state)
                + ". " + WidgetSyncText.lastSuccess(context, state);
        views.setContentDescription(R.id.widget_sync_action, description);
        views.setOnClickPendingIntent(R.id.widget_sync_action, action == WidgetActionPolicy.Action.DETAILS
                ? SyncAllWidgetProvider.detailsIntent(context, widgetId) : SyncAllWidgetProvider.syncIntent(context, widgetId, state));
        if (expanded) {
            views.setTextViewText(R.id.widget_sync_status, expandedText(context, state));
            views.setContentDescription(R.id.widget_sync_status, context.getString(R.string.widget_sync_details) + ". " + description);
            views.setOnClickPendingIntent(R.id.widget_sync_status, SyncAllWidgetProvider.detailsIntent(context, widgetId));
        }
        return views;
    }
}
