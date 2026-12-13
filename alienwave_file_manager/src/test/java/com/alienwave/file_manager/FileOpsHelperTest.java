package com.alienwave.file_manager;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FileOpsHelperTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void listsDirectoriesFirstAndRespectsHiddenAndQuery() throws Exception {
        File root = tmp.newFolder("root");
        File sub = new File(root, "Archive");
        assertTrue(sub.mkdir());
        assertTrue(new File(root, ".hidden").createNewFile());
        assertTrue(new File(root, "notes.txt").createNewFile());
        assertTrue(new File(root, "app.apk").createNewFile());

        List<File> visible = FileOpsHelper.listEntries(root, false, "", FileOpsHelper.SORT_NAME);
        assertEquals(3, visible.size());
        assertEquals("Archive", visible.get(0).getName());
        assertEquals("app.apk", visible.get(1).getName());
        assertEquals("notes.txt", visible.get(2).getName());

        List<File> all = FileOpsHelper.listEntries(root, true, "", FileOpsHelper.SORT_NAME);
        assertEquals(4, all.size());

        List<File> filtered = FileOpsHelper.listEntries(root, true, "apk", FileOpsHelper.SORT_NAME);
        assertEquals(1, filtered.size());
        assertEquals("app.apk", filtered.get(0).getName());

        List<FileOpsHelper.FileEntry> snap = FileOpsHelper.snapshotDirectory(root, false);
        assertEquals(3, snap.size());
        List<FileOpsHelper.FileEntry> sortedBySize = FileOpsHelper.filterAndSortEntries(snap, "", FileOpsHelper.SORT_SIZE);
        assertTrue(sortedBySize.get(0).isDirectory);
    }

    @Test
    public void copiesMovesAndDeletesFilesSafely() throws Exception {
        File dirA = tmp.newFolder("a");
        File dirB = tmp.newFolder("b");
        File src = new File(dirA, "hello.txt");
        try (FileOutputStream out = new FileOutputStream(src)) {
            out.write("alienwave".getBytes(StandardCharsets.UTF_8));
        }

        File copyTarget = FileOpsHelper.buildUniqueTarget(dirB, src.getName());
        FileOpsHelper.copyRecursively(src, copyTarget);
        assertTrue(src.exists());
        assertTrue(copyTarget.exists());
        assertEquals(9L, copyTarget.length());

        File secondCopy = FileOpsHelper.buildUniqueTarget(dirB, src.getName());
        assertEquals("hello (1).txt", secondCopy.getName());

        FileOpsHelper.moveFile(copyTarget, secondCopy);
        assertFalse(copyTarget.exists());
        assertTrue(secondCopy.exists());

        assertTrue(FileOpsHelper.deleteRecursively(dirB));
        assertFalse(dirB.exists());
    }

    @Test
    public void sanitizesNamesAndResolvesMimeAndGlyphs() {
        assertEquals("notes.txt", FileOpsHelper.sanitizeEntryName(" /notes.txt\\ "));
        assertEquals("", FileOpsHelper.sanitizeEntryName(".."));
        assertEquals("application/vnd.android.package-archive", FileOpsHelper.guessMimeType("settings.apk"));
        assertEquals("text/plain", FileOpsHelper.guessMimeType("todo.md"));
        assertEquals("1.5 KB", FileOpsHelper.formatBytes(1536));
        assertEquals(BrutalistUi.GLYPH_DIR, BrutalistUi.glyphKindFor(true, "DCIM"));
        assertEquals(BrutalistUi.GLYPH_APK, BrutalistUi.glyphKindFor(false, "app.apk"));
        assertEquals(BrutalistUi.GLYPH_IMG, BrutalistUi.glyphKindFor(false, "shot.png"));
        assertEquals(BrutalistUi.GLYPH_DOC, BrutalistUi.glyphKindFor(false, "readme.txt"));
    }
}
