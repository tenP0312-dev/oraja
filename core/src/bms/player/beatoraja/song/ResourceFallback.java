package bms.player.beatoraja.song;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Per-load index used only after the driver's normal extension search fails. */
public final class ResourceFallback {
	private final Map<String, Map<String, SongResource>> folders = new HashMap<>();

	public SongResource find(SongResource requested, String... extensions) throws IOException {
		SongResource parent = requested.parent();
		if (parent == null) return null;
		String name = requested.name();
		int dot = name.lastIndexOf('.');
		String stem = dot < 0 ? name : name.substring(0, dot);
		Map<String, SongResource> files = folders.get(parent.cacheKey());
		if (files == null) {
			files = new HashMap<>();
			Set<String> ambiguous = new HashSet<>();
			List<SongResource> children;
			try {
				children = parent.list();
			} catch (NoSuchFileException | NotDirectoryException e) {
				children = List.of(); // The whole folder is missing, so the resource is too.
			}
			for (SongResource file : children) {
				String filename = file.name();
				int i = filename.lastIndexOf('.');
				if (i < 0) continue;
				String key = filename.substring(0, i) + filename.substring(i).toLowerCase(Locale.ROOT);
				if (files.put(key, file) != null) ambiguous.add(key);
			}
			ambiguous.forEach(files::remove);
			folders.put(parent.cacheKey(), files);
		}
		for (String extension : extensions) {
			SongResource file = files.get(stem + "." + extension);
			if (file != null && !file.isDirectory()) return file;
		}
		return null;
	}
}
