package me.maxistar.gitsy;

import org.junit.Test;
import static org.junit.Assert.*;

public class FolderLabelTest {
    @Test public void keepsDistinctParentsAndUnicode() {
        assertEquals("Phone › Documents › Notes", FolderLabel.external("primary:Documents/Notes", "Phone").full);
        assertEquals("Phone › Work › Notes", FolderLabel.external("primary:Work/Notes", "Phone").full);
        FolderLabel card = FolderLabel.external("ABCD-1234:Docs/Мои заметки/日記", "Phone");
        assertEquals("ABCD-1234 › Docs › Мои заметки › 日記", card.fit(value -> true));
        assertEquals("ABCD-1234 › … › Мои заметки › 日記", card.fit(value -> false));
    }

    @Test public void opaqueIdentifiersNeedProviderLookup() {
        assertNull(FolderLabel.external("12345", "Phone"));
        assertEquals("Drive › Notes", new FolderLabel("Drive", "Notes").full);
        assertEquals("Drive", new FolderLabel("Drive", "").full);
    }
}
