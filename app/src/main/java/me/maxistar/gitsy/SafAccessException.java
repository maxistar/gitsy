package me.maxistar.gitsy;

import java.io.FileNotFoundException;
import java.io.IOException;

final class SafAccessException extends IOException {
    SafAccessException(Throwable cause) { super("Selected folder is unavailable", cause); }

    static Exception wrapIfAccessFailure(Exception error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof SafAccessException) return (Exception) current;
            if (current instanceof SecurityException || current instanceof FileNotFoundException
                    || current instanceof IllegalArgumentException) {
                return new SafAccessException(error);
            }
            current = current.getCause();
        }
        return error;
    }
}
