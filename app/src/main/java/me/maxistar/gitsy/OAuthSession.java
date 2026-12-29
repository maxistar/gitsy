package me.maxistar.gitsy;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

final class OAuthSession {
    static final class Reconnect extends IOException {
        Reconnect() { super("OAuth authorization required"); }
    }

    String access;
    String refresh;
    long expires;
    String state;
    String verifier;
    String device;
    String code;
    int interval;
    boolean rotating;

    interface Records {
        OAuthSession load() throws Exception;
        void save(OAuthSession session) throws Exception;
        OAuthSession refresh(String token) throws Exception;
    }

    private static final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    static Object lock(String account) {
        return locks.computeIfAbsent(account, ignored -> new Object());
    }

    static String resolve(String account, Records records, long now) throws Exception {
        synchronized (lock(account)) {
            OAuthSession value = records.load();
            if (!value.rotating && value.expires > now + 120000 && value.access != null) {
                return value.access;
            }
            if (value.refresh == null) throw new Reconnect();
            value.rotating = true;
            records.save(value);
            OAuthSession next;
            try {
                next = records.refresh(value.refresh);
            } catch (Reconnect revoked) {
                value.access = null;
                value.refresh = null;
                records.save(value);
                throw revoked;
            }
            if (next.access == null || next.refresh == null) throw new IOException();
            records.save(next);
            return next.access;
        }
    }
}
