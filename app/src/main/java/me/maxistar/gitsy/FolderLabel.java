package me.maxistar.gitsy;

import java.util.function.Predicate;

final class FolderLabel {
    final String full;
    private final String compact;

    FolderLabel(String storage, String path) {
        String[] parts = path.split("/");
        full = path.isEmpty() ? storage : storage + " › " + path.replace("/", " › ");
        int n = parts.length;
        compact = n <= 2 ? full : storage + " › … › " + parts[n - 2] + " › " + parts[n - 1];
    }

    static FolderLabel external(String id, String phone) {
        int colon = id.indexOf(':');
        if (colon <= 0) return null;
        String volume = id.substring(0, colon);
        return new FolderLabel("primary".equals(volume) ? phone : volume, id.substring(colon + 1));
    }

    String fit(Predicate<String> fits) {
        return fits.test(full) ? full : compact;
    }
}
