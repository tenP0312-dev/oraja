package bms.player.beatoraja.play.bga;

import bms.player.beatoraja.song.ResourceFallback;
import bms.player.beatoraja.song.SongResources;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BgaResourceResolutionTest {
	@Test void preserveDottedStemAndArenaFormatPriority(@TempDir Path root) throws Exception {
		Files.createFile(root.resolve("intro.mp4"));
		Files.createFile(root.resolve("intro.part.PNG"));
		Files.createFile(root.resolve("clip.avi"));
		Files.createFile(root.resolve("clip.mp4"));
		var directory = SongResources.local(root);
		var lookup = new ResourceFallback();
		for (String name : new String[]{"intro.part.PNG", "intro.part.bmp"}) {
			var resolved = BGAProcessor.resolveVisual(directory, name, lookup);
			assertTrue(Files.isSameFile(root.resolve("intro.part.PNG"), resolved.localPath().orElseThrow()));
		}
		assertEquals("clip.mp4", BGAProcessor.resolveVisual(directory, "clip.avi", lookup).name());
		assertNull(BGAProcessor.resolveVisual(directory, "intro.empty.png", lookup));
		assertNull(BGAProcessor.resolveVisual(directory, null, lookup));
	}
}
