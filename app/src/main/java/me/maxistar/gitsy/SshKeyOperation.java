package me.maxistar.gitsy;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;

/** Process-local mutation reservation; never retains a screen or a Context. */
final class SshKeyOperation {
    static final SshKeyOperation INSTANCE = new SshKeyOperation();
    private boolean running;
    private Thread owner;
    private long sequence;
    private boolean failed;
    private boolean unconsumed;
    private final Set<Runnable> listeners = new HashSet<>();
    synchronized boolean isRunning() { return running; }
    synchronized boolean failed() { return failed; }
    synchronized long sequence() { return sequence; }
    synchronized boolean consumeResult() {
        if (running || !unconsumed) return false;
        unconsumed = false; return true;
    }
    synchronized void observe(Runnable listener) { listeners.add(listener); }
    synchronized void remove(Runnable listener) { listeners.remove(listener); }
    <T> T mutate(Callable<T> mutation) throws Exception {
        synchronized (this) {
            if (running && owner != Thread.currentThread())
                throw new IllegalStateException("SSH identity operation in progress");
            // Serialize synchronous mutations with the generation reservation.
            return mutation.call();
        }
    }
    boolean start(Callable<?> operation) {
        synchronized (this) {
            if (running) return false;
            running = true; failed = false; unconsumed = false; sequence++;
        }
        notifyListeners();
        new Thread(() -> {
            synchronized (this) { owner = Thread.currentThread(); }
            boolean error = true;
            try { operation.call(); error = false; }
            catch (Exception failure) { /* Publish only a secret-free failure state. */ }
            finally {
                synchronized (this) {
                    owner = null; running = false; failed = error; unconsumed = true;
                }
                notifyListeners();
            }
        }, "gitsy-ssh-key-generation").start();
        return true;
    }
    private void notifyListeners() {
        Runnable[] callbacks;
        synchronized (this) { callbacks = listeners.toArray(new Runnable[0]); }
        for (Runnable callback : callbacks) callback.run();
    }
}
