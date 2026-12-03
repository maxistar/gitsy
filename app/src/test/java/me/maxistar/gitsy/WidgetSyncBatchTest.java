package me.maxistar.gitsy;

import org.junit.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class WidgetSyncBatchTest {
    static class Memory implements WidgetSyncStore.Backend {
        String json;
        public String read() { return json; }
        public void write(String value) { json = value; }
    }
    private final Memory memory = new Memory();
    private final WidgetSyncStore store = new WidgetSyncStore(memory, "process");
    private final ProjectExecutionGate gate = new ProjectExecutionGate();
    private final Map<String, ProjectModel> projects = new LinkedHashMap<>();
    private ProjectModel project(String id) {
        ProjectModel p = new ProjectModel("https://example.invalid/repo", "user", "secret", "content://folder");
        p.folderName = id; p.setStatus(ProjectModel.STATUS_READY); projects.put(id, p); return p;
    }
    private WidgetSyncBatch batch(WidgetSyncBatch.Execute execute) {
        return new WidgetSyncBatch(store, gate, new WidgetSyncBatch.Projects() {
            public List<String> load() { return new ArrayList<>(projects.keySet()); }
            public ProjectModel find(String id) { return projects.get(id); }
        }, execute);
    }
    private WidgetSyncState.Item success(ProjectModel p) {
        return new WidgetSyncState.Item(p.getFolderName(), WidgetSyncState.Outcome.SUCCESS, "none");
    }
    @Test public void fullSuccessPersistsButPartialRunDoesNotAdvanceTimestamp() {
        project("a"); project("b"); project("c");
        batch(this::success).run(store.begin(1), () -> true, () -> false, () -> {});
        assertEquals(WidgetSyncState.Status.SUCCESS, store.read().status);
        long previous = store.read().lastSuccess; assertTrue(previous > 0);
        batch(p -> "b".equals(p.folderName) ? new WidgetSyncState.Item("b", WidgetSyncState.Outcome.FAILED, "transient")
                : success(p)).run(store.begin(2), () -> true, () -> false, () -> {});
        assertEquals(WidgetSyncState.Status.PARTIAL, store.read().status);
        assertEquals(2, store.read().successes()); assertEquals(previous, store.read().lastSuccess);
        assertFalse(memory.json.contains("secret")); assertFalse(memory.json.contains("https://"));
    }
    @Test public void emptyAndOfflineNeverExecuteOrSucceed() {
        AtomicInteger executions = new AtomicInteger();
        WidgetSyncBatch batch = batch(p -> { executions.incrementAndGet(); return success(p); });
        batch.run(store.begin(1), () -> true, () -> false, () -> {});
        assertEquals(WidgetSyncState.Status.EMPTY, store.read().status);
        ProjectModel p = project("a");
        batch.run(store.begin(2), () -> false, () -> false, () -> {});
        assertEquals(WidgetSyncState.Status.OFFLINE, store.read().status);
        assertEquals(ProjectModel.STATUS_READY, p.getStatus());
        assertEquals(0, executions.get()); assertEquals(0, store.read().lastSuccess);
    }
    @Test public void busyAndRemovedAreSkippedAndNewProjectsWaitForNextTap() {
        project("a"); project("b"); project("c");
        gate.tryAcquire("b");
        batch(p -> { if (p.folderName.equals("a")) { projects.remove("c"); project("new"); } return success(p); })
                .run(store.begin(1), () -> true, () -> false, () -> {});
        assertEquals(3, store.read().projectIds.size()); assertEquals(3, store.read().items.size());
        assertEquals(1, store.read().successes()); assertEquals(WidgetSyncState.Status.PARTIAL, store.read().status);
        assertTrue(gate.isActive("b")); assertFalse(gate.isActive("a"));
        assertEquals("busy", store.read().items.get(1).reason); assertEquals("removed", store.read().items.get(2).reason);
    }
    @Test public void duplicateRequestsCannotCreateSuccessorsAndLateResultsCannotOverwriteNewRun() {
        String id = store.begin(1); assertNull(store.begin(2));
        store.finish(id, WidgetSyncState.Status.START_FAILED, 3);
        String next = store.begin(4); assertNotEquals(id, next);
        store.finish(id, WidgetSyncState.Status.INTERRUPTED, 5);
        assertTrue(store.isRunning(next));
    }
    @Test public void coldProcessReconcilesInterruptionWithoutRetry() {
        project("a"); String id = store.begin(1); store.projects(id, Arrays.asList("a"));
        WidgetSyncStore restarted = new WidgetSyncStore(memory, "different-process");
        assertEquals(WidgetSyncState.Status.INTERRUPTED, restarted.read().status);
        assertFalse(restarted.isRunning(id)); assertEquals(0, restarted.read().lastSuccess);
        assertEquals(WidgetSyncState.Status.INTERRUPTED, new WidgetSyncStore(memory, "third-process").read().status);
    }
    @Test public void cancellationAndExecutionExceptionReleaseGateAndPreserveLastSuccess() {
        project("a");
        batch(p -> { throw new Exception("secret error"); }).run(store.begin(1), () -> true, () -> false, () -> {});
        assertEquals(WidgetSyncState.Status.INTERRUPTED, store.read().status); assertFalse(gate.isActive("a"));
        batch(this::success).run(store.begin(2), () -> true, () -> true, () -> {});
        assertEquals(WidgetSyncState.Status.INTERRUPTED, store.read().status); assertEquals(0, store.read().lastSuccess);
        assertFalse(memory.json.contains("secret error"));
    }
    @Test public void attentionAllowsIndependentProjectsToComplete() {
        project("a"); project("b");
        batch(p -> p.folderName.equals("a") ? WidgetProjectOutcome.from(p, new SafAccessException(new SecurityException("secret")))
                : success(p)).run(store.begin(1), () -> true, () -> false, () -> {});
        assertEquals(WidgetSyncState.Status.ATTENTION, store.read().status); assertEquals(1, store.read().successes());
        assertEquals("folder_access", store.read().items.get(0).reason); assertEquals(0, store.read().lastSuccess);
    }
    @Test public void simultaneousTapsReserveOneBatchAcrossStoreInstances() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<String> reserve = () -> { start.await(); return new WidgetSyncStore(memory, "process").begin(1); };
            Future<String> first = threads.submit(reserve), second = threads.submit(reserve); start.countDown();
            assertNotEquals(first.get(5, TimeUnit.SECONDS) == null, second.get(5, TimeUnit.SECONDS) == null);
        } finally { threads.shutdownNow(); }
    }
    @Test public void corruptStateIsInterruptedAndInitialStateIsNeverRun() {
        assertEquals(WidgetSyncState.Status.NEVER, store.read().status);
        memory.json = "broken"; assertEquals(WidgetSyncState.Status.INTERRUPTED, store.read().status);
    }
}
