package me.maxistar.gitsy;

final class WidgetActionPolicy {
    enum Action { SYNC, NONE, DETAILS }
    static Action action(WidgetSyncState.Status status) {
        switch (status) {
            case NEVER: case SUCCESS: case OFFLINE: return Action.SYNC;
            case RUNNING: return Action.NONE;
            default: return Action.DETAILS;
        }
    }
    static boolean accepts(WidgetSyncState current, String renderedRunId) {
        return action(current.status) == Action.SYNC && current.runId.equals(renderedRunId);
    }
    static boolean expanded(float width, float height, float requiredHeight) {
        return width >= 180 && height >= requiredHeight;
    }
}
