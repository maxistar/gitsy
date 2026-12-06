package me.maxistar.gitsy;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class CompactWidgetTest {
    @Test public void allStatesHaveIntentionalActions() {
        WidgetSyncState state = new WidgetSyncState();
        for (WidgetSyncState.Status status : WidgetSyncState.Status.values()) {
            state.status = status;
            WidgetActionPolicy.Action expected = status == WidgetSyncState.Status.RUNNING
                    ? WidgetActionPolicy.Action.NONE
                    : status == WidgetSyncState.Status.NEVER || status == WidgetSyncState.Status.SUCCESS
                    || status == WidgetSyncState.Status.OFFLINE
                    ? WidgetActionPolicy.Action.SYNC : WidgetActionPolicy.Action.DETAILS;
            assertEquals(expected, WidgetActionPolicy.action(status));
            assertEquals(expected == WidgetActionPolicy.Action.SYNC, WidgetActionPolicy.accepts(state, state.runId));
            assertFalse(WidgetActionPolicy.accepts(state, "stale"));
            assertFalse(WidgetActionPolicy.accepts(state, null));
        }
    }
    @Test public void textRequiresWidthAndMeasuredHeight() {
        assertFalse(WidgetActionPolicy.expanded(48, 48, 100));
        assertFalse(WidgetActionPolicy.expanded(179, 300, 100));
        assertFalse(WidgetActionPolicy.expanded(240, 99, 100));
        assertTrue(WidgetActionPolicy.expanded(180, 100, 100));
        assertTrue(WidgetActionPolicy.expanded(320, 200, 150));
    }
    @Test public void renderedReservationIsAtomicAndExplicitRetryRemainsAvailable() {
        WidgetSyncStore store = new WidgetSyncStore(new WidgetSyncBatchTest.Memory(), "owner");
        String first = store.beginRendered(1, ""); assertNotNull(first);
        assertNull(store.beginRendered(2, ""));
        store.finish(first, WidgetSyncState.Status.OFFLINE, 3);
        String retry = store.beginRendered(4, first); assertNotNull(retry);
        assertNull(store.beginRendered(4, first));
        assertNull(store.beginRendered(4, retry));
        store.finish(retry, WidgetSyncState.Status.SUCCESS, 6);
        assertNull(store.beginRendered(7, first));
        assertNotNull(store.beginRendered(7, retry));
    }
    @Test public void feedbackOnlyForNewTerminalOnceAndNeverForHistoricalRecovery() {
        AtomicInteger calls = new AtomicInteger();
        WidgetResultFeedback feedback = new WidgetResultFeedback(state -> calls.incrementAndGet());
        WidgetSyncBatchTest.Memory memory = new WidgetSyncBatchTest.Memory();
        WidgetSyncStore store = new WidgetSyncStore(memory, "owner", feedback);
        String id = store.begin(1);
        feedback.completed(store.read()); assertEquals(0, calls.get());
        assertNull(store.begin(2)); store.projects(id, java.util.Arrays.asList("a"));
        store.finish(id, WidgetSyncState.Status.OFFLINE, 3);
        store.finish(id, WidgetSyncState.Status.START_FAILED, 4);
        feedback.completed(store.read()); store.read(); assertEquals(1, calls.get());
        store.begin(5);
        WidgetSyncStore restored = new WidgetSyncStore(memory, "new-process", new WidgetResultFeedback(s -> calls.incrementAndGet()));
        assertEquals(WidgetSyncState.Status.INTERRUPTED, restored.read().status);
        assertEquals(1, calls.get());
        String retry = restored.begin(6); restored.finish(retry, WidgetSyncState.Status.EMPTY, 7);
        assertEquals(2, calls.get());
    }
    @Test public void unavailableFeedbackCannotAffectResult() {
        WidgetSyncStore store = new WidgetSyncStore(new WidgetSyncBatchTest.Memory(), "owner",
                new WidgetResultFeedback(s -> { throw new IllegalStateException("suppressed"); }));
        String id = store.begin(1); store.finish(id, WidgetSyncState.Status.START_FAILED, 2);
        assertEquals(WidgetSyncState.Status.START_FAILED, store.read().status);
        assertEquals(id, store.read().runId);
    }
}
