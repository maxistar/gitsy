package me.maxistar.gitsy;

import org.eclipse.jgit.lib.ProgressMonitor;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class CloneProgressTrackerTest {
    @Test public void knownGitTasksAdvanceThroughEqualStagesMonotonically() {
        List<CloneProgress> updates = new ArrayList<>();
        CloneProgressTracker tracker = new CloneProgressTracker(updates::add);
        tracker.beginClone();

        tracker.beginTask("Receiving objects", 10);
        tracker.update(5);
        tracker.endTask();
        tracker.beginTask("Resolving deltas", 10);
        tracker.update(5);
        tracker.endTask();
        tracker.beginTask("Checking out files", 10);
        tracker.update(5);
        tracker.endTask();
        tracker.beginExport(2);
        tracker.updateExport(1);
        tracker.updateExport(2);

        assertTrue(updates.stream().anyMatch(p -> p.getOverallPercent() == 33));
        assertTrue(updates.stream().anyMatch(p -> p.getOverallPercent() == 49));
        assertTrue(updates.stream().anyMatch(p -> p.getOverallPercent() == 66));
        assertEquals(CloneProgress.Stage.EXPORTING, updates.get(updates.size() - 1).getStage());
        assertLessOrEqual(updates);
        assertTrue(updates.stream().noneMatch(p -> p.getOverallPercent() == 100));

        tracker.complete();
        assertEquals(100, updates.get(updates.size() - 1).getOverallPercent());
    }

    @Test public void unknownGitWorkRemainsIndeterminateUntilAStageTransition() {
        List<CloneProgress> updates = new ArrayList<>();
        CloneProgressTracker tracker = new CloneProgressTracker(updates::add);
        tracker.beginClone();
        tracker.beginTask("Receiving objects", ProgressMonitor.UNKNOWN);
        int updateCount = updates.size();

        tracker.update(100);
        tracker.endTask();

        assertEquals(updateCount, updates.size());
        CloneProgress current = updates.get(updates.size() - 1);
        assertEquals(CloneProgress.Stage.RECEIVING, current.getStage());
        assertTrue(current.isIndeterminate());
        assertEquals(0, current.getOverallPercent());

        tracker.beginTask("Resolving deltas", ProgressMonitor.UNKNOWN);
        current = updates.get(updates.size() - 1);
        assertEquals(CloneProgress.Stage.PREPARING, current.getStage());
        assertTrue(current.isIndeterminate());
        assertEquals(33, current.getOverallPercent());
    }

    @Test public void exportCannotReachHundredPercentUntilCloneCompletes() {
        List<CloneProgress> updates = new ArrayList<>();
        CloneProgressTracker tracker = new CloneProgressTracker(updates::add);
        tracker.beginClone();
        tracker.beginExport(1);
        tracker.updateExport(1);

        assertTrue(updates.stream().noneMatch(p -> p.getOverallPercent() == 100));
        tracker.complete();
        assertEquals(100, updates.get(updates.size() - 1).getOverallPercent());
        assertFalse(updates.get(updates.size() - 1).isIndeterminate());
    }

    @Test public void emptyExportUsesIndeterminateProgressUntilSuccessfulCompletion() {
        List<CloneProgress> updates = new ArrayList<>();
        CloneProgressTracker tracker = new CloneProgressTracker(updates::add);
        tracker.beginClone();
        tracker.beginExport(0);

        CloneProgress current = updates.get(updates.size() - 1);
        assertEquals(CloneProgress.Stage.EXPORTING, current.getStage());
        assertTrue(current.isIndeterminate());
        assertEquals(66, current.getOverallPercent());

        tracker.complete();
        assertEquals(100, updates.get(updates.size() - 1).getOverallPercent());
    }

    private static void assertLessOrEqual(List<CloneProgress> updates) {
        int previous = -1;
        for (CloneProgress update : updates) {
            assertTrue("progress moved backwards", update.getOverallPercent() >= previous);
            previous = update.getOverallPercent();
        }
    }
}
