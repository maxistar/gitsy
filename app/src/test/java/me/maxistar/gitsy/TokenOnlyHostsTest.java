package me.maxistar.gitsy;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TokenOnlyHostsTest {
    @Test
    public void listedHostsRequireToken() {
        assertTrue(TokenOnlyHosts.requiresToken("https://github.com/example/notes.git"));
        assertTrue(TokenOnlyHosts.requiresToken("HTTPS://GitHub.COM/example/notes.git"));
        assertTrue(TokenOnlyHosts.requiresToken("  https://user@github.com/example/notes.git "));
        assertTrue(TokenOnlyHosts.requiresToken("https://dev.azure.com/org/project/_git/notes"));
    }

    @Test
    public void everythingElseKeepsPassword() {
        String[] addresses = {
                null, "", "https://", "https://git", "not a url",
                "https://gitlab.com/example/notes.git",
                "https://git.example.org/notes.git",
                "https://github.com.example.org/notes.git",
                "https://example.org/github.com/notes.git",
                "http://github.com/example/notes.git",
                "ssh://git@github.com/example/notes.git",
                "git@github.com:example/notes.git",
        };
        for (String address : addresses) {
            assertFalse(String.valueOf(address), TokenOnlyHosts.requiresToken(address));
        }
    }
}
