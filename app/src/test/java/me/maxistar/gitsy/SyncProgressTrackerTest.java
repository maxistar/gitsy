package me.maxistar.gitsy;

import org.eclipse.jgit.lib.ProgressMonitor;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SyncProgressTrackerTest {
    @Test public void pullReconciliationAndPushUseSeparateMonotonicRanges() {
        List<SyncProgress> updates = new ArrayList<>();
        SyncProgressTracker tracker = new SyncProgressTracker(updates::add, 0);
        tracker.beginImport();
        tracker.beginGit();

        ProgressMonitor pull = tracker.pullMonitor();
        pull.start(1);
        pull.beginTask("Receiving objects", 100);
        pull.update(50);
        assertEquals(35, latest(updates));
        pull.endTask();
        tracker.afterPull();
        assertEquals(40, latest(updates));

        tracker.afterReconciliation();
        assertEquals(50, latest(updates));
        ProgressMonitor push = tracker.pushMonitor();
        push.start(1);
        push.beginTask("Writing objects", 100);
        push.update(50);
        assertEquals(55, latest(updates));
        push.endTask();
        tracker.afterPush();
        assertEquals(60, latest(updates));

        assertMonotonic(updates);
    }

    @Test public void unknownNetworkTotalAdvancesOnlyWhenOperationCompletes() {
        List<SyncProgress> updates = new ArrayList<>();
        SyncProgressTracker tracker = new SyncProgressTracker(updates::add, 0);
        tracker.beginGit();
        ProgressMonitor pull = tracker.pullMonitor();
        pull.start(1);
        pull.beginTask("Receiving objects", ProgressMonitor.UNKNOWN);
        pull.update(50);

        assertEquals(30, latest(updates));
        pull.endTask();
        assertEquals(40, latest(updates));
        assertMonotonic(updates);
    }

    @Test public void successReachesHundredOnlyAfterExportCompletes() {
        List<SyncProgress> updates = new ArrayList<>();
        SyncProgressTracker tracker = new SyncProgressTracker(updates::add, 0);
        tracker.beginImport();
        tracker.beginGit();
        tracker.afterPull();
        tracker.afterReconciliation();
        tracker.afterPush();
        tracker.beginExport();

        assertEquals(60, latest(updates));
        tracker.complete();
        assertEquals(100, latest(updates));
        assertTrue(updates.stream().noneMatch(progress -> progress.getOverallPercent() > 60
                && progress.getOverallPercent() < 100));
        assertMonotonic(updates);
    }

    private static int latest(List<SyncProgress> updates) {
        return updates.get(updates.size() - 1).getOverallPercent();
    }

    private static void assertMonotonic(List<SyncProgress> updates) {
        int previous = -1;
        for (SyncProgress progress : updates) {
            assertTrue("progress moved backwards", progress.getOverallPercent() >= previous);
            previous = progress.getOverallPercent();
        }
    }
}
