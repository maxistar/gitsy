package me.maxistar.gitsy;

import java.io.IOException;

/** Safe to display even when the underlying document contains personal data. */
final class SafRecoveryException extends IOException {
    SafRecoveryException() {
        super("File recovery requires attention");
    }
}
