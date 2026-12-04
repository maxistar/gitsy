package me.maxistar.gitsy;

import java.util.function.Consumer;

/** Process-local, at-most-once feedback for the single accepted batch; never a replay queue. */
final class WidgetResultFeedback {
    private final Consumer<WidgetSyncState> sink;
    private String pending;
    WidgetResultFeedback(Consumer<WidgetSyncState> sink) { this.sink = sink; }
    synchronized void accepted(String runId) { pending = runId; }
    void completed(WidgetSyncState state) {
        synchronized (this) {
            if (state.status == WidgetSyncState.Status.NEVER || state.status == WidgetSyncState.Status.RUNNING
                    || !state.runId.equals(pending)) return;
            pending = null;
        }
        try { sink.accept(state); }
        catch (RuntimeException ignored) { /* Feedback failure cannot change synchronization results. */ }
    }
}
