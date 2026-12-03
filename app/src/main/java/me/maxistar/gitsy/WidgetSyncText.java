package me.maxistar.gitsy;

import android.content.Context;
import java.text.DateFormat;
import java.util.Date;

final class WidgetSyncText {
    static String status(Context context, WidgetSyncState state) {
        switch (state.status) {
            case RUNNING: return context.getString(R.string.widget_sync_progress, state.items.size(), state.projectIds.size());
            case SUCCESS: return context.getString(R.string.widget_sync_success, state.successes());
            case PARTIAL: return context.getString(R.string.widget_sync_partial, state.successes(), state.projectIds.size());
            case ATTENTION: return context.getString(R.string.widget_sync_attention, state.successes(), state.projectIds.size());
            case OFFLINE: return context.getString(R.string.widget_sync_offline);
            case EMPTY: return context.getString(R.string.widget_sync_empty);
            case START_FAILED: return context.getString(R.string.widget_sync_start_failed);
            case INTERRUPTED: return context.getString(R.string.widget_sync_interrupted);
            default: return context.getString(R.string.widget_sync_never);
        }
    }
    static String lastSuccess(Context context, WidgetSyncState state) {
        return state.lastSuccess == 0 ? context.getString(R.string.widget_sync_last_never)
                : context.getString(R.string.widget_sync_last, DateFormat.getDateTimeInstance(
                        DateFormat.SHORT, DateFormat.SHORT, context.getResources().getConfiguration().getLocales().get(0)).format(new Date(state.lastSuccess)));
    }
    static int reason(String reason) {
        if ("ssh_unknown".equals(reason)) return R.string.widget_sync_ssh_unknown;
        if ("ssh_changed".equals(reason)) return R.string.widget_sync_ssh_changed;
        if ("ssh_identity".equals(reason) || "ssh_attention".equals(reason)) return R.string.widget_sync_ssh_identity;
        if ("authentication".equals(reason)) return R.string.widget_sync_auth;
        if ("folder_access".equals(reason)) return R.string.widget_sync_folder;
        if ("busy".equals(reason)) return R.string.widget_sync_busy;
        if ("removed".equals(reason)) return R.string.widget_sync_removed;
        return R.string.widget_sync_failed;
    }
}
