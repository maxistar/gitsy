package me.maxistar.gitsy;

import java.util.ArrayList;
import java.util.List;

/** Non-secret summary of explicit widget requests, never project credentials or URLs. */
final class WidgetSyncState {
    enum Status { NEVER, RUNNING, SUCCESS, PARTIAL, ATTENTION, OFFLINE, EMPTY, START_FAILED, INTERRUPTED }
    enum Outcome { SUCCESS, FAILED, ATTENTION, SKIPPED }
    static final class Item {
        String projectId;
        Outcome outcome;
        String reason;
        Item(String id, Outcome outcome, String reason) {
            this.projectId = id; this.outcome = outcome; this.reason = reason;
        }
    }
    String runId = "";
    String owner = "";
    Status status = Status.NEVER;
    long startedAt;
    long finishedAt;
    long lastSuccess;
    List<String> projectIds = new ArrayList<>();
    List<Item> items = new ArrayList<>();
    int successes() { return count(Outcome.SUCCESS); }
    int attention() { return count(Outcome.ATTENTION); }
    private int count(Outcome outcome) {
        int count = 0;
        for (Item item : items) if (item.outcome == outcome) count++;
        return count;
    }
    void finish(long now) {
        finishedAt = now;
        if (projectIds.isEmpty()) status = Status.EMPTY;
        else if (items.size() != projectIds.size()) status = Status.INTERRUPTED;
        else if (successes() == projectIds.size()) { status = Status.SUCCESS; lastSuccess = now; }
        else status = attention() > 0 ? Status.ATTENTION : Status.PARTIAL;
    }
}
