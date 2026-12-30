package me.maxistar.gitsy;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Servers that reject account passwords for Git over HTTPS. Affects wording only. */
final class TokenOnlyHosts {
    private TokenOnlyHosts() {
    }

    static boolean requiresToken(String address) {
        if (address == null) return false;
        try {
            URI uri = new URI(address.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return host.equals("github.com") || host.equals("dev.azure.com");
        } catch (URISyntaxException ignored) {
            return false;
        }
    }
}
