package bms.player.beatoraja;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

/** Adapted from beatoraja 0.9.0 SafeFiles for Arena's JSON and gzip formats. */
final class SafeFiles {
    private SafeFiles() {}

    static void writeJson(Path path, String json, boolean gzip) throws IOException {
        Path target = Files.exists(path) ? path.toRealPath() : path.toAbsolutePath();
        // createTempFile would force 0600. A plain create follows the user's default permissions.
        Path temp = Files.createFile(target.getParent().resolve(".oraja-" + UUID.randomUUID() + ".tmp"));
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE);
                 OutputStream raw = Channels.newOutputStream(channel);
                 OutputStream out = gzip ? new GZIPOutputStream(raw) : raw;
                 OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                writer.write(json);
                writer.flush();
                if (out instanceof GZIPOutputStream compressed) compressed.finish();
                channel.force(true);
            }
            keepPermissions(target, temp);
            replace(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Best effort: a volume that cannot change permissions must not fail the save. */
    private static void keepPermissions(Path target, Path temp) {
        try {
            if (Files.exists(target)) Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target));
        } catch (IOException | UnsupportedOperationException ignored) {
            // Windows has no POSIX permissions; keep the defaults of the new file.
        }
    }

    private static void replace(Path temp, Path target) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AccessDeniedException busy) {
                // Windows may briefly lock the target. Never truncate it on failure.
                if (attempt == 5) throw busy;
                try {
                    Thread.sleep(20L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw busy;
                }
            }
        }
    }
}
