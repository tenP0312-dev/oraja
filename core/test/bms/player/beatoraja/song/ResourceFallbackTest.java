package bms.player.beatoraja.song;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ResourceFallbackTest {
	@Test void mixedExtensionsKeepStemAndPriority(@TempDir Path dir) throws Exception {
		Files.createFile(dir.resolve("A.part.Ogg"));
		Files.createFile(dir.resolve("A.part.WAV"));
		Files.createFile(dir.resolve("A.part.Mp4"));
		var index = new ResourceFallback();
		var target = SongResources.local(dir.resolve("A.part.bmp"));
		assertEquals("A.part.WAV", index.find(target, "wav", "ogg").name());
		assertEquals("A.part.Mp4", index.find(target, "mp4").name());
		assertNull(index.find(target, "png"));
		assertNull(index.find(SongResources.local(dir.resolve("a.part.wav")), "wav"));
		assertNull(index.find(SongResources.local(dir.resolve("nofolder/a.wav")), "wav"));
	}
}
