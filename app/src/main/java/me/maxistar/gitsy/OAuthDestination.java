package me.maxistar.gitsy;

import java.net.URI;

final class OAuthDestination {
    static boolean valid(String account, long id, String address) {
        if (account == null || !account.matches("(github|gitlab):[1-9][0-9]*") || id <= 0) return false;
        String host = account.startsWith("github:") ? "github.com" : "gitlab.com";
        String prefix = "https://" + host + "/";
        if (address == null || !address.startsWith(prefix) || !address.endsWith(".git")) return false;
        String path = address.substring(prefix.length());
        if (!path.matches("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)+")) return false;
        for (String part : path.split("/")) {
            if (part.equals(".") || part.equals("..") || part.equals(".git")) return false;
        }
        return true;
    }

    static boolean matchesCallback(URI uri) {
        return "https".equals(uri.getScheme()) && "gitsy.de".equals(uri.getRawAuthority())
                && "/oauth/gitlab/callback".equals(uri.getRawPath()) && uri.getFragment() == null;
    }
}
