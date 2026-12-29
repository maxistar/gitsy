package me.maxistar.gitsy;

import org.junit.Test;
import java.io.IOException;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class OAuthSessionTest {
    private static final String ACCOUNT = "github:123";

    private static final class Memory implements OAuthSession.Records {
        OAuthSession current = new OAuthSession();
        int calls;
        Exception error;
        Memory() { current.refresh = "original"; }
        public OAuthSession load() throws Exception {
            if (current == null) throw new OAuthSession.Reconnect();
            return current;
        }
        public void save(OAuthSession session) { current = session; }
        public OAuthSession refresh(String token) throws Exception {
            calls++;
            assertEquals("original", token);
            assertTrue(current.rotating);
            if (error != null) throw error;
            OAuthSession next = new OAuthSession();
            next.access = "new";
            next.refresh = "replacement";
            next.expires = 1000000;
            return next;
        }
    }

    @Test public void concurrentProjectsRotateOnce() throws Exception {
        Memory records = new Memory();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> run = () -> {
            start.await();
            return OAuthSession.resolve(ACCOUNT, records, 1000);
        };
        try {
            Future<String> first = pool.submit(run);
            Future<String> second = pool.submit(run);
            start.countDown();
            assertEquals("new", first.get(5, TimeUnit.SECONDS));
            assertEquals("new", second.get(5, TimeUnit.SECONDS));
            assertEquals(1, records.calls);
            assertEquals("replacement", records.current.refresh);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test public void interruptedRotationThenRejectedGrantStopsDailyWork() throws Exception {
        Memory records = new Memory();
        records.error = new IOException();
        ProjectModel project = new ProjectModel("https://github.com/x/y.git", "", "", "folder");
        project.bindOAuth(ACCOUNT, 42);
        project.setStatus(ProjectModel.STATUS_SYNC_ERROR);
        SyncFailureClassifier classifier = new SyncFailureClassifier();
        ScheduledProjectEligibility eligibility = new ScheduledProjectEligibility();
        try {
            OAuthSession.resolve(ACCOUNT, records, 0);
            fail();
        } catch (IOException lost) {
            project.setSyncFailureCategory(classifier.classify(lost, project));
        }
        assertTrue(records.current.rotating);
        assertTrue(eligibility.isEligible(project));
        records.error = new OAuthSession.Reconnect();
        try {
            OAuthSession.resolve(ACCOUNT, records, 0);
            fail();
        } catch (OAuthSession.Reconnect revoked) {
            project.setSyncFailureCategory(classifier.classify(revoked, project));
        }
        assertFalse(eligibility.isEligible(project));
        assertNull(records.current.refresh);
        assertThrows(OAuthSession.Reconnect.class, () -> OAuthSession.resolve(ACCOUNT, records, 0));
        assertEquals(2, records.calls);
    }

    @Test public void disconnectCannotBeOverwrittenByInFlightRotation() throws Exception {
        Memory records = new Memory();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<?> removal;
            synchronized (OAuthSession.lock(ACCOUNT)) {
                removal = worker.submit(() -> {
                    synchronized (OAuthSession.lock(ACCOUNT)) { records.current = null; }
                });
                OAuthSession.resolve(ACCOUNT, records, 0);
            }
            removal.get(5, TimeUnit.SECONDS);
            assertThrows(OAuthSession.Reconnect.class, () -> OAuthSession.resolve(ACCOUNT, records, 0));
        } finally {
            worker.shutdownNow();
        }
    }
}
