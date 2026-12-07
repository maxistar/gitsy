package me.maxistar.gitsy;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

final class WidgetToastFeedback {
    private static WidgetResultFeedback instance;
    static synchronized WidgetResultFeedback get(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            Handler main = new Handler(Looper.getMainLooper());
            instance = new WidgetResultFeedback(state -> main.post(() -> {
                try { Toast.makeText(app, text(app, state), Toast.LENGTH_LONG).show(); }
                catch (RuntimeException ignored) { /* Persistent state is the primary feedback. */ }
            }));
        }
        return instance;
    }
    static String text(Context context, WidgetSyncState state) {
        switch (state.status) {
            case SUCCESS: return context.getString(R.string.widget_result_success, state.successes());
            case PARTIAL: case ATTENTION:
                return context.getString(R.string.widget_result_partial, state.successes(), state.projectIds.size());
            case OFFLINE: return context.getString(R.string.widget_result_offline);
            case EMPTY: return context.getString(R.string.widget_result_empty);
            case START_FAILED: return context.getString(R.string.widget_result_start_failed);
            default: return context.getString(R.string.widget_result_interrupted);
        }
    }
}
