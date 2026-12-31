package bms.player.beatoraja;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SafeFilesTest {
    @Test
    void replacesPlainAndCompressedJson(@TempDir Path dir) throws Exception {
        String json = "{\"name\":\"難易度表\"}";
        for (String name : new String[]{"course.json", "table.bmt", "replay.brd"}) {
            Path target = Files.writeString(dir.resolve(name), "old");
            boolean gzip = !name.endsWith(".json");
            SafeFiles.writeJson(target, json, gzip);
            try (var stream = gzip ? new GZIPInputStream(Files.newInputStream(target)) : Files.newInputStream(target)) {
                assertEquals(json, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    void savingKeepsExistingPermissionsAndDefaultsForNewFiles(@TempDir Path dir) throws Exception {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Path plain = Files.createFile(dir.resolve("plain"));
        Path fresh = dir.resolve("new.json");
        SafeFiles.writeJson(fresh, "{}", false);
        assertEquals(Files.getPosixFilePermissions(plain), Files.getPosixFilePermissions(fresh));
        var shared = PosixFilePermissions.fromString("rw-rw-r--");
        Files.setPosixFilePermissions(fresh, shared);
        SafeFiles.writeJson(fresh, "{}", false);
        assertEquals(shared, Files.getPosixFilePermissions(fresh));
    }

    @Test
    void failedReplacementCleansTemporaryFile(@TempDir Path dir) throws Exception {
        Path target = Files.createDirectory(dir.resolve("busy"));
        Path existing = Files.writeString(target.resolve("existing"), "old");
        assertThrows(IOException.class, () -> SafeFiles.writeJson(target, "new", true));
        assertEquals("old", Files.readString(existing));
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count());
        }
    }
}
