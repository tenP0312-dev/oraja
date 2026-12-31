package bms.player.beatoraja.song;

import java.beans.IntrospectionException;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import bms.player.beatoraja.SQLiteDatabaseAccessor;
import bms.player.beatoraja.Validatable;
import bms.player.beatoraja.song.archive.SongArchives;
import javafx.util.Pair;
import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.ResultSetHandler;
import org.apache.commons.dbutils.handlers.BeanListHandler;
import org.apache.commons.dbutils.handlers.MapListHandler;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConfig.JournalMode;
import org.sqlite.SQLiteConfig.SynchronousMode;
import org.sqlite.SQLiteDataSource;

import bms.model.*;

/**
 * 楽曲データベースへのアクセスクラス
 * 
 * @author exch
 */
public class SQLiteSongDatabaseAccessor extends SQLiteDatabaseAccessor implements SongDatabaseAccessor {
	private static final Logger logger = LoggerFactory.getLogger(SQLiteSongDatabaseAccessor.class);

	private SQLiteDataSource ds;

	private final Path root;

	private final ResultSetHandler<List<SongData>> songhandler = new BeanListHandler<SongData>(SongData.class);
	private final ResultSetHandler<List<FolderData>> folderhandler = new BeanListHandler<FolderData>(FolderData.class);

	private final QueryRunner qr;

	private volatile boolean scanSongArchives;
	
	private List<SongDatabaseAccessorPlugin> plugins = new ArrayList();
	/**
	 * Used in updateSongDatas and it's variants. This design is based on an assumption that we cannot delete an
	 * directory at runtime. Therefore, we can cache the result of the parent directory's existence so we don't
	 * have to query it every time we updating the inner directory
	 */
	private Set<String> checkedParent = new HashSet<>();
	
	public SQLiteSongDatabaseAccessor(String filepath, String[] bmsroot) throws ClassNotFoundException {
		this(filepath, bmsroot, false);
	}

	public SQLiteSongDatabaseAccessor(String filepath, String[] bmsroot, boolean scanSongArchives)
			throws ClassNotFoundException {
		super(new Table("folder", 
				new Column("title", "TEXT"),
				new Column("subtitle", "TEXT"),
				new Column("command", "TEXT"),
				new Column("path", "TEXT", 0, 1),
				new Column("banner", "TEXT"),
				new Column("parent", "TEXT"),
				new Column("type", "INTEGER"),
				new Column("date", "INTEGER"),
				new Column("adddate", "INTEGER"),
				new Column("max", "INTEGER")
				),
				new Table("song",
						new Column("md5", "TEXT", 1, 0),
						new Column("sha256", "TEXT", 1, 0),
                        new Column("parsercompatibility", "INTEGER"),
						new Column("title", "TEXT"),
						new Column("subtitle", "TEXT"),
						new Column("genre", "TEXT"),
						new Column("artist", "TEXT"),
						new Column("subartist", "TEXT"),
						new Column("tag", "TEXT"),
						new Column("path", "TEXT", 0, 1),
						new Column("folder", "TEXT"),
						new Column("stagefile", "TEXT"),
						new Column("banner", "TEXT"),
						new Column("backbmp", "TEXT"),
						new Column("preview", "TEXT"),
						new Column("parent", "TEXT"),
						new Column("level", "INTEGER"),
						new Column("difficulty", "INTEGER"),
						new Column("maxbpm", "INTEGER"),
						new Column("minbpm", "INTEGER"),
						new Column("length", "INTEGER"),
						new Column("mode", "INTEGER"),
						new Column("judge", "INTEGER"),
						new Column("feature", "INTEGER"),
						new Column("content", "INTEGER"),
						new Column("date", "INTEGER"),
						new Column("favorite", "INTEGER"),
						new Column("adddate", "INTEGER"),
						new Column("notes", "INTEGER"),
						new Column("charthash", "TEXT")
						));
		
		Class.forName("org.sqlite.JDBC");
		SQLiteConfig conf = new SQLiteConfig();
		// Folder refreshes run in the background. Keep the last committed song
		// snapshot readable instead of turning SQLITE_BUSY into an empty bar list.
		conf.setSharedCache(false);
		conf.setJournalMode(JournalMode.WAL);
		conf.setBusyTimeout(5_000);
		conf.setSynchronous(SynchronousMode.OFF);
		ds = new SQLiteDataSource(conf);
		ds.setUrl("jdbc:sqlite:" + filepath);
		qr = new QueryRunner(ds);
		this.scanSongArchives = scanSongArchives;
		root = Paths.get(".");
		createTable();
	}
		
	public void addPlugin(SongDatabaseAccessorPlugin plugin) {
		plugins.add(plugin);
	}

	/** Updates archive scanning when the launcher changes the opt-in before play starts. */
	public void setScanSongArchives(boolean scanSongArchives) {
		this.scanSongArchives = scanSongArchives;
	}
	
	/**
	 * 楽曲データベースを初期テーブルを作成する。 すでに初期テーブルを作成している場合は何もしない。
	 */
	private void createTable() {
		try {
			// songテーブル作成(存在しない場合)
			validate(qr);
			
			if(qr.query("PRAGMA TABLE_INFO(song)", new MapListHandler()).stream().anyMatch(m -> m.get("name").equals("sha256") && (int)(m.get("pk")) == 1)) {
				qr.update("ALTER TABLE [song] RENAME TO [old_song]");
				validate(qr);
				qr.update("INSERT INTO song SELECT "
						+ "md5, sha256, title, subtitle, genre, artist, subartist, tag, path,"
						+ "folder, stagefile, banner, backbmp, preview, parent, level, difficulty,"
						+ "maxbpm, minbpm, length, mode, judge, feature, content,"
						+ "date, favorite, notes, adddate, charthash "
						+ "FROM old_song GROUP BY path HAVING MAX(adddate)");
				qr.update("DROP TABLE old_song");
			}
		} catch (SQLException e) {
			logger.error("楽曲データベース初期化中の例外:{}", e.getMessage());
		}
	}

	
	/**
	 * 楽曲を取得する
	 * 
	 * @param key
	 *            属性
	 * @param value
	 *            属性値
	 * @return 検索結果
	 */
	public SongData[] getSongDatas(String key, String value) {
		try {
			final List<SongData> m = qr.query("SELECT * FROM song WHERE " + key + " = ?", songhandler, value);
			return Validatable.removeInvalidElements(m).toArray(new SongData[0]);
		} catch (Exception e) {
			e.printStackTrace();
			logger.error("song.db更新時の例外:{}", e.getMessage());
		}
		return SongData.EMPTY;
	}

	@Override
	public SongData[] getSongDatasByParents(String[] parents) {
		if (parents == null || parents.length == 0) {
			return SongData.EMPTY;
		}
		try {
			List<SongData> songs = new ArrayList<>();
			List<String> uniqueParents = Arrays.stream(parents)
					.filter(Objects::nonNull)
					.filter(parent -> !parent.isBlank())
					.distinct()
					.toList();
			for (int offset = 0; offset < uniqueParents.size(); offset += 500) {
				List<String> chunk = uniqueParents.subList(offset, Math.min(offset + 500, uniqueParents.size()));
				String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
				songs.addAll(qr.query(
						"SELECT * FROM song WHERE parent IN (" + placeholders + ")",
						songhandler,
						chunk.toArray()));
			}
			return Validatable.removeInvalidElements(songs).toArray(new SongData[0]);
		} catch (Exception e) {
			logger.error("song.db更新時の例外:{}", e.getMessage());
		}
		return SongData.EMPTY;
	}

	/**
	 * MD5/SHA256で指定した楽曲をまとめて取得する
	 * 
	 * @param hashes
	 *            楽曲のMD5/SHA256
	 * @return 取得した楽曲
	 */
	public SongData[] getSongDatas(String[] hashes) {
		try {
			StringBuilder md5str = new StringBuilder();
			StringBuilder sha256str = new StringBuilder();
			for (String hash : hashes) {
				if (hash.length() > 32) {
					if (sha256str.length() > 0) {
						sha256str.append(',');
					}
					sha256str.append('\'').append(hash).append('\'');
				} else {
					if (md5str.length() > 0) {
						md5str.append(',');
					}
					md5str.append('\'').append(hash).append('\'');
				}
			}
			List<SongData> m = qr.query("SELECT * FROM song WHERE md5 IN (" + md5str.toString() + ") OR sha256 IN ("
					+ sha256str.toString() + ")", songhandler);
			
			// 検索並び順保持
			List<SongData> sorted = m.stream().sorted((a, b) -> {
				int aIndexSha256 = -1,aIndexMd5 = -1,bIndexSha256 = -1,bIndexMd5 = -1;
				for(int i = 0;i < hashes.length;i++) {
					if(hashes[i].equals(a.getSha256())) aIndexSha256 = i;
					if(hashes[i].equals(a.getMd5())) aIndexMd5 = i;
					if(hashes[i].equals(b.getSha256())) bIndexSha256 = i;
					if(hashes[i].equals(b.getMd5())) bIndexMd5 = i;
				}
			    int aIndex = Math.min((aIndexSha256 == -1 ? Integer.MAX_VALUE : aIndexSha256), (aIndexMd5 == -1 ? Integer.MAX_VALUE : aIndexMd5));
			    int bIndex = Math.min((bIndexSha256 == -1 ? Integer.MAX_VALUE : bIndexSha256), (bIndexMd5 == -1 ? Integer.MAX_VALUE : bIndexMd5));
			    return bIndex - aIndex;
            }).collect(Collectors.toList());

			SongData[] validated = Validatable.removeInvalidElements(sorted).toArray(new SongData[0]);
			return validated;
		} catch (Exception e) {
			e.printStackTrace();
			logger.error("song.db更新時の例外:{}", e.getMessage());
		}

		return SongData.EMPTY;
	}

	public SongData[] getSongDatas(String sql, String score, String scorelog, String info) {
      	try (Connection conn = qr.getDataSource().getConnection()) {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("ATTACH DATABASE '" + score + "' as scoredb");
                stmt.execute("ATTACH DATABASE '" + scorelog + "' as scorelogdb");
                List<SongData> m = new ArrayList<>();

                if(info != null) {
                    stmt.execute("ATTACH DATABASE '" + info + "' as infodb");
                    String s = "SELECT DISTINCT md5, song.sha256 AS sha256, title, subtitle, genre, artist, subartist,path,folder,stagefile,banner,backbmp,parent,level,difficulty,"
                            + "maxbpm,minbpm,song.mode AS mode, judge, feature, content, song.date AS date, favorite, song.notes AS notes, adddate, preview, length, charthash"
                            + " FROM song INNER JOIN (information LEFT OUTER JOIN (score LEFT OUTER JOIN scorelog ON score.sha256 = scorelog.sha256) ON information.sha256 = score.sha256) "
                            + "ON song.sha256 = information.sha256 WHERE " + sql;
                    ResultSet rs = stmt.executeQuery(s);
                    m = songhandler.handle(rs);
    				// System.out.println(s + " -> result : " + m.size());
                    stmt.execute("DETACH DATABASE infodb");
                } else {
                    String s = "SELECT DISTINCT md5, song.sha256 AS sha256, title, subtitle, genre, artist, subartist,path,folder,stagefile,banner,backbmp,parent,level,difficulty,"
                            + "maxbpm,minbpm,song.mode AS mode, judge, feature, content, song.date AS date, favorite, song.notes AS notes, adddate, preview, length, charthash"
                            + " FROM song LEFT OUTER JOIN (score LEFT OUTER JOIN scorelog ON score.sha256 = scorelog.sha256) ON song.sha256 = score.sha256 WHERE " + sql;
                    ResultSet rs = stmt.executeQuery(s);
                    m = songhandler.handle(rs);
                }
                stmt.execute("DETACH DATABASE scorelogdb");
                stmt.execute("DETACH DATABASE scoredb");
                return Validatable.removeInvalidElements(m).toArray(new SongData[0]);
            } catch(Throwable e) {
                e.printStackTrace();
            }
		} catch(Throwable e) {
			e.printStackTrace();			
		}

		return SongData.EMPTY;

	}

	@Override
	public SongData[] getSongDatasByMode(int mode, int limit) {
		try {
			List<SongData> m = qr.query("SELECT * FROM song WHERE mode = ? GROUP BY sha256 LIMIT ?",
					songhandler, mode, Math.max(1, limit));
			return Validatable.removeInvalidElements(m).toArray(new SongData[0]);
		} catch (Exception e) {
			logger.error("song.db読み込み時の例外:{}", e.getMessage());
		}
		return SongData.EMPTY;
	}

	public SongData[] getSongDatasByText(String text) {
		try {
			List<SongData> m = qr.query(
					"SELECT * FROM song WHERE rtrim(title||' '||subtitle||' '||artist||' '||subartist||' '||genre) LIKE ?"
							+ " GROUP BY sha256",songhandler, "%" + text + "%");
			return Validatable.removeInvalidElements(m).toArray(new SongData[0]);
		} catch (Exception e) {
			logger.error("song.db更新時の例外:{}", e.getMessage());
		}

		return SongData.EMPTY;
	}
	
	/**
	 * 楽曲を取得する
	 * 
	 * @param key
	 *            属性
	 * @param value
	 *            属性値
	 * @return 検索結果
	 */
	public FolderData[] getFolderDatas(String key, String value) {
		try {
			final List<FolderData> m = qr.query("SELECT * FROM folder WHERE " + key + " = ?", folderhandler, value);
			return m.toArray(new FolderData[m.size()]);
		} catch (Exception e) {
			logger.error("song.db更新時の例外:{}", e.getMessage());
		}

		return FolderData.EMPTY;
	}

	/**
	 * 楽曲を更新する
	 * 
	 * @param songs 更新する楽曲
	 */
	public void setSongDatas(SongData[] songs) {
		try (Connection conn = qr.getDataSource().getConnection()){
			conn.setAutoCommit(false);

			for (SongData sd : songs) {
				this.insert(qr, conn, "song", sd);
			}
			conn.commit();
			conn.close();
		} catch (Exception e) {
			logger.error("song.db更新時の例外:{}", e.getMessage());
		}
	}

    @Override
    public boolean refreshParserMetadata(SongData decoded) {
        if (decoded == null || !bms.player.beatoraja.BMSIRParserCompatibility
                .isCurrentMetadata(decoded.getParsercompatibility())
                || decoded.getSha256() == null || decoded.getMd5() == null
                || !decoded.getSha256().matches("[a-fA-F0-9]{64}")
                || !decoded.getMd5().matches("[a-fA-F0-9]{32}")) return false;
        try {
            return qr.update("UPDATE song SET notes=?, feature=?, parsercompatibility=?, charthash=? "
                    + "WHERE sha256=? AND md5=? AND COALESCE(parsercompatibility,0) BETWEEN 0 AND 3",
                    decoded.getNotes(), decoded.getFeature(), decoded.getParsercompatibility(),
                    decoded.getCharthash(), decoded.getSha256(), decoded.getMd5()) > 0;
        } catch (SQLException error) {
            logger.warn("Parser catalog metadata refresh failed: {}", error.getMessage());
            return false;
        }
    }

	/**
	 * データベースを更新する
	 * 
	 * @param path
	 *            LR2のルートパス
	 */
	public void updateSongDatas(String path, String[] bmsroot, boolean updateAll, boolean updateParentWhenMissing, SongInformationAccessor info) {
		updateSongDatas(path, bmsroot, updateAll, updateParentWhenMissing, info, new SongDatabaseUpdateListener());
	}

	/**
	 * @param listener must be provided, cannot be null
	 */
	public void updateSongDatas(String path, String[] bmsroot, boolean updateAll, boolean updateParentWhenMissing, SongInformationAccessor info, SongDatabaseUpdateListener listener) {
		if(bmsroot == null || bmsroot.length == 0) {
			logger.warn("楽曲ルートフォルダが登録されていません");
			return;
		}
		if (path != null) {
			Path requestedPath = Paths.get(path);
			Path archive = SongArchives.archivePath(requestedPath);
			if (archive != null) {
				Path archiveParent = archive.toAbsolutePath().normalize().getParent();
				if (archiveParent == null) {
					logger.warn("アーカイブ更新対象の親フォルダを解決できません: {}", path);
					return;
				}
				path = archiveParent.toString();
				updateParentWhenMissing = false;
			}
		}
		if (updateParentWhenMissing && path != null && Paths.get(path).toAbsolutePath().getParent() != null) {
			String parent = Paths.get(path).toAbsolutePath().getParent().toString();
			if (!checkedParent.contains(parent)) {
				try {
					List<FolderData> folders = qr.query("SELECT * FROM folder WHERE path = '" + parent + "'", folderhandler);
					if (folders.isEmpty()) {
						// We're updating an inner bms directory and it's parent it's not present
						// Therefore, we need to hijack the parameter 'path' to it's parent directory to correctly
						// setup the folder hierarchy
						path = parent;
						checkedParent.add(parent);
					}
				} catch (Exception e) {
					logger.error("song.db更新時の例外:{}", e.getMessage());
					return ;
				}
			}
		}
		SongDatabaseUpdater updater = new SongDatabaseUpdater(updateAll, bmsroot, info);
		updater.updateSongDatas(path == null ? Stream.of(bmsroot).map(Paths::get) : Stream.of(Paths.get(path)), listener, path == null);
	}
	
	/**
	 * song database更新用クラス
	 * 
	 * @author exch
	 */
	class SongDatabaseUpdater {

		private final boolean updateAll;
		private final String[] bmsroot;

		private SongInformationAccessor info;

		public SongDatabaseUpdater(boolean updateAll, String[] bmsroot, SongInformationAccessor info) {
			this.updateAll = updateAll;
			this.bmsroot = bmsroot;
			this.info = info;
		}

		private void removeUnregistered(Connection conn, String table, List<Path> roots) throws SQLException {
			// Compare actual path components. SQL LIKE treats %, _ and sibling prefixes as matches.
			// A row must also be spelled the way this scan stores it: a row left from another
			// spelling of the same root (relative, absolute, letter case) would duplicate its chart.
			List<String> prefixes = Arrays.stream(bmsroot).map(p -> storedPath(Paths.get(p))).toList();
			List<String> removed = qr.query(conn, "SELECT path FROM " + table, rs -> {
				List<String> stale = new ArrayList<>();
				while (rs.next()) {
					String value = rs.getString(1);
					if (value == null || ("folder".equals(table) && (value.startsWith("LR2files")
							|| value.endsWith(".lr2folder")))) continue;
					Path stored = normalized(Paths.get(value));
					if (!underRoot(stored, roots) || !spelledUnder(value, prefixes)) stale.add(value);
				}
				return stale;
			});
			try (PreparedStatement delete = conn.prepareStatement("DELETE FROM " + table + " WHERE path = ?")) {
				for (String path : removed) {
					delete.setString(1, path);
					delete.executeUpdate();
				}
			}
		}

		private boolean underRoot(Path stored, List<Path> roots) {
			for (Path configured : roots) if (stored.startsWith(configured)) return true;
			return false;
		}

		private boolean spelledUnder(String value, List<String> prefixes) {
			for (String prefix : prefixes) {
				// The working directory itself is stored as an empty prefix.
				if (prefix.isEmpty()) {
					if (!Paths.get(value).isAbsolute()) return true;
				} else if (value.equals(prefix) || value.startsWith(
						prefix.endsWith(File.separator) ? prefix : prefix + File.separator)) {
					return true;
				}
			}
			return false;
		}

		private void updateSongDatas(Stream<Path> paths, SongDatabaseUpdateListener listener, boolean allRoots) {
			long time = System.currentTimeMillis();
			SongDatabaseUpdaterProperty property = new SongDatabaseUpdaterProperty(Calendar.getInstance().getTimeInMillis() / 1000, info, listener);
			if(info != null) {
				info.startUpdate();
			}
			try (Connection conn = ds.getConnection()) {
				property.conn = conn;
				conn.setAutoCommit(false);
				// 楽曲のタグ,FAVORITEの保持
				for (SongData record : qr.query(conn, "SELECT sha256, tag, favorite FROM song", songhandler)) {
					if (record.getTag().length() > 0) {
						property.tags.put(record.getSha256(), record.getTag());
					}
					if (record.getFavorite() > 0) {
						property.favorites.put(record.getSha256(), record.getFavorite());
					}
				}
				// Rebuild by forcing a parse, never by clearing the last good snapshot first.
				property.rebuild = updateAll;
				if (allRoots) {
					List<Path> roots = Arrays.stream(bmsroot).map(Paths::get)
							.map(SQLiteSongDatabaseAccessor::normalized).distinct().toList();
					removeUnregistered(conn, "folder", roots);
					removeUnregistered(conn, "song", roots);
				}

				paths.parallel().forEach((p) -> {
					try {
						BMSFolder folder = new BMSFolder(p, bmsroot);
						folder.processDirectory(property);
					} catch (IOException | SQLException | IllegalArgumentException | ReflectiveOperationException | IntrospectionException e) {
						logger.error("楽曲データベース更新時の例外:{}", e.getMessage());
					}
				});
				conn.commit();
			} catch (Exception e) {
				logger.error("楽曲データベース更新時の例外:{}", e.getMessage());
				e.printStackTrace();
			}

			if(info != null) {
				info.endUpdate();
			}
			long nowtime = System.currentTimeMillis();
			logger.info("楽曲更新完了 : Time - {} 1曲あたりの時間 - {}", nowtime - time, property.listener.getBMSFilesCount() > 0 ? (nowtime - time) / property.listener.getBMSFilesCount() : "不明");
			if (property.listener.getArchivesScanned() > 0) {
				logger.info("楽曲アーカイブ走査完了: 対象={} 成功={} 拒否={}",
						property.listener.getArchivesScanned(), property.listener.getArchivesLoaded(),
						property.listener.getArchivesRejected());
			}
		}

	}
	
	private static Path normalized(Path path) {
		return path.toAbsolutePath().normalize();
	}

	/** The spelling of a scanned path in the song and folder tables. */
	private String storedPath(Path path) {
		return path.startsWith(root) ? root.relativize(path).toString() : path.toString();
	}

	private class BMSFolder {
		
		public final Path path;
		public boolean updateFolder = true;
		private boolean txt = false;
		private final List<Path> bmsfiles = new ArrayList<Path>();
		private final List<BMSFolder> dirs = new ArrayList<BMSFolder>();
		private final Set<String> archiveEntries = new HashSet<>();
		private final Map<String, PreviewCandidate> archivePreviews = new HashMap<>();
		private String previewpath = null;
		private final String[] bmsroot;
		private final long lastModifiedTime;
		private final String title;
		private final Path physicalArchive;

		public BMSFolder(Path path, String[] bmsroot) {
			this(path, bmsroot, -1, path.getFileName() == null ? path.toString() : path.getFileName().toString(), null);
		}

		private BMSFolder(Path path, String[] bmsroot, long lastModifiedTime, String title, Path physicalArchive) {
			this.path = path;
			this.bmsroot = bmsroot;
			this.lastModifiedTime = lastModifiedTime;
			this.title = title;
			this.physicalArchive = physicalArchive;
		}
		
		private void processDirectory(SongDatabaseUpdaterProperty property)
				throws IOException, SQLException, ReflectiveOperationException, IllegalArgumentException, InvocationTargetException, IntrospectionException {
			final Path directory = normalized(path);
			if (!property.visited.add(directory)) return;
			final String recordKey = SongUtils.crc32(path.toString(), bmsroot, root.toString());
			final List<SongData> records = qr.query(property.conn,
					physicalArchive == null
							? "SELECT path, date, preview, parsercompatibility FROM song WHERE folder = ?"
							: "SELECT path, date, preview, parsercompatibility FROM song WHERE parent = ?",
					songhandler,
					recordKey);
			final List<FolderData> folders = qr.query(property.conn, "SELECT path,date FROM folder WHERE parent = ?",
					folderhandler, SongUtils.crc32(path.toString(), bmsroot, root.toString()));
			// CRCs group candidates but are not unique. An archive owns all its virtual descendants.
			records.removeIf(record -> {
				Path stored = normalized(Paths.get(record.getPath()));
				return physicalArchive == null ? !directory.equals(stored.getParent()) : !stored.startsWith(directory);
			});
			folders.removeIf(folder -> !directory.equals(normalized(Paths.get(folder.getPath())).getParent()));
			if (!SongArchives.isVirtualPath(path)) {
			try (DirectoryStream<Path> paths = Files.newDirectoryStream(path)) {

				// Explicit lower-priority selection of auto-generated previews.
				String autoPreviewFile = null;

				// TODO: Use .hasNext() method of Directory stream to resume directory processing even when a file has an error (such as having too long a name)
				for (Path p : paths) {
					if(Files.isDirectory(p)) {
						dirs.add(new BMSFolder(p, bmsroot));
					} else if (!Files.isRegularFile(p) && !Files.notExists(p)) {
						// Directory enumeration succeeded but metadata may be inaccessible.
						folders.removeIf(folder -> folder != null && normalized(Paths.get(folder.getPath())).equals(normalized(p)));
						records.removeIf(record -> normalized(Paths.get(record.getPath())).equals(normalized(p)));
					} else if (scanSongArchives && SongArchives.isSupportedArchive(p)) {
						try {
							SongArchives.ArchiveContents contents = SongArchives.readContents(p);
							BMSFolder archive = new BMSFolder(
									SongArchives.virtualRoot(p, contents.rootDirectory()),
									bmsroot,
									SongArchives.revisionToken(p),
									p.getFileName().toString(), p);
							archive.addArchiveFiles(p, contents);
							if (!archive.bmsfiles.isEmpty()) {
								dirs.add(archive);
							}
							property.listener.archiveLoaded();
						} catch (IOException e) {
							String failure = SongArchives.failureDescription(e);
							property.listener.archiveRejected(failure);
							retainFailedArchiveFolder(folders, p);
							logger.warn("楽曲アーカイブ読み込み拒否: {} ({})", p, failure);
						}
					} else {
						final String s = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
						if (!txt && s.endsWith(".txt")) {
							txt = true;
						}
						if (previewpath == null) {
							if(s.startsWith("preview") && (s.endsWith(".wav") ||
															s.endsWith(".ogg") ||
															s.endsWith(".mp3") ||
															s.endsWith(".flac"))) {
								
								// Hand-made previews and auto-generated previews with this tool (https://github.com/MikiraSora/BmsPreviewAudioGenerator)
								// can clash. We will try picking auto-generated ones as the last resort (indicated by the specific default name).
								if (s.startsWith("preview_auto_generator")) {
									autoPreviewFile = p.getFileName().toString();
								}
								else {
									previewpath = p.getFileName().toString();
								}
							}
						}
						if (s.endsWith(".bms") || s.endsWith(".bme") || s.endsWith(".bml") || s.endsWith(".pms")
								|| s.endsWith(".bmson") || s.endsWith(".osu")) {
							bmsfiles.add(p);
						}
					}
				}

				// No manual preview file found. Try selecting an auto-preview one.
				if (previewpath == null && autoPreviewFile != null) {
					previewpath = autoPreviewFile;
				}
			} catch (java.nio.file.DirectoryIteratorException e) {
				throw e.getCause();
			}
			}

			final boolean containsBMS = bmsfiles.size() > 0;
			property.listener.addBMSFilesCount(bmsfiles.size());
			Pair<Integer, Integer> countPair = this.processBMSFolder(records, property);
			Integer skipCount = countPair.getKey();
			Integer newCount = countPair.getValue();
			property.listener.addProcessedBMSFilesCount(skipCount + newCount);
			property.listener.addNewBMSFilesCount(newCount);

			Map<Path, FolderData> remainingFolders = new HashMap<>();
			for (FolderData folder : folders) {
				if (folder != null) remainingFolders.put(normalized(Paths.get(folder.getPath())), folder);
			}
			for (BMSFolder child : dirs) {
				FolderData record = remainingFolders.remove(normalized(child.path));
				if (record == null || property.rebuild) continue;
				try {
					child.updateFolder = record.getDate() != child.getLastModifiedTime();
				} catch (IOException e) {
					logger.warn("Cannot read folder timestamp: {}", child.path, e);
				}
			}

			if(!containsBMS) {
				dirs.parallelStream().forEach(bf -> {
					try {
						bf.processDirectory(property);
					} catch (IOException | SQLException | IllegalArgumentException | ReflectiveOperationException | IntrospectionException e) {
						logger.error("楽曲データベース更新時の例外:{}", e.getMessage());
					}					
				});
			}

			// folderテーブルの更新
			if (updateFolder) {
				final String s = storedPath(path)
						+ File.separatorChar;
				// System.out.println("folder更新 : " + s);
				Path parentpath = path.getParent();
				if(parentpath == null) {
					parentpath = path.toAbsolutePath().getParent();
				}
				FolderData folder = new FolderData();
				folder.setTitle(title);
				folder.setPath(s);
				folder.setParent(parentpath == null ? "e2977170" : SongUtils.crc32(parentpath.toString(), bmsroot, root.toString()));
				folder.setDate((int) getLastModifiedTime());
				folder.setAdddate((int) property.updatetime);

				SQLiteSongDatabaseAccessor.this.insert(qr, property.conn, "folder", folder);
			}
			// ディレクトリ内に存在しないフォルダレコードを削除
			remainingFolders.values().forEach(folder -> {
				try {
					Path missing = normalized(Paths.get(folder.getPath()));
					// A separately configured root may be offline underneath a readable parent.
					for (String configured : bmsroot) {
						if (normalized(Paths.get(configured)).startsWith(missing)) return;
					}
					String prefix = folder.getPath();
					if (!prefix.endsWith(File.separator)) prefix += File.separator;
					qr.update(property.conn, "DELETE FROM folder WHERE instr(path, ?) = 1", prefix);
					qr.update(property.conn, "DELETE FROM song WHERE instr(path, ?) = 1", prefix);
				} catch (SQLException e) {
					logger.error("ディレクトリ内に存在しないフォルダレコード削除の例外:{}", e.getMessage());
				}
			});
		}

		private void addArchiveFiles(Path archive, SongArchives.ArchiveContents contents) {
			for (String entry : contents.entries()) {
				if (contents.rootDirectory() != null && !entry.startsWith(contents.rootDirectory() + "/")) {
					continue;
				}
				String filename = Path.of(entry).getFileName().toString();
				String lowerName = filename.toLowerCase(Locale.ROOT);
				archiveEntries.add(SongArchives.canonicalKey(entry));
				if (!txt && lowerName.endsWith(".txt")) {
					txt = true;
				}
				if (isPreviewFile(lowerName)) {
					String directory = archiveDirectory(entry);
					PreviewCandidate candidate = archivePreviews.computeIfAbsent(
							SongArchives.canonicalKey(directory), ignored -> new PreviewCandidate());
					if (lowerName.startsWith("preview_auto_generator")) {
						candidate.auto = filename;
					} else if (candidate.manual == null) {
						candidate.manual = filename;
					}
				}
				if (isArchiveChartFile(lowerName)) {
					bmsfiles.add(SongArchives.virtualPath(archive, entry, contents.rootDirectory()));
				}
			}
		}

		private void retainFailedArchiveFolder(List<FolderData> folders, Path archive) {
			String marker = archive.getFileName() + "!";
			for (int index = 0; index < folders.size(); index++) {
				FolderData folder = folders.get(index);
				if (folder != null && folder.getPath().contains(marker)) {
					folders.set(index, null);
				}
			}
		}

		/**
		 * @return a pair, first is the count of charts that are already registered, second is the count of new charts.
		 */
		private Pair<Integer, Integer> processBMSFolder(List<SongData> records, SongDatabaseUpdaterProperty property) {
			int skipCount = 0, newCount = 0;
			BMSDecoder bmsdecoder = null;
			BMSONDecoder bmsondecoder = null;
			OSUDecoder osudecoder = null;
			Map<Path, SongData> remaining = new HashMap<>();
			for (SongData record : records) remaining.put(normalized(Paths.get(record.getPath())), record);
			for (Path path : bmsfiles) {
				long lastModifiedTime = -1;
				try {
					lastModifiedTime = getLastModifiedTime(path);
				} catch (IOException e) {
//					throw new RuntimeException(e);
				}
				boolean update = true;
				String pathname = storedPath(path);
				SongData previous = remaining.remove(normalized(path));
				if (previous != null) {
					pathname = previous.getPath();
					// Old parser metadata is re-parsed in place; only this scan's files are touched.
					if (!property.rebuild && previous.getDate() == lastModifiedTime && bms.player.beatoraja.BMSIRParserCompatibility
                                .isCurrentMetadata(previous.getParsercompatibility())) {
						update = false;

						final String oldPreview = previous.getPreview() == null ? "" : previous.getPreview();
						final String newPreview = resolvePreview(path, oldPreview);
						if (!oldPreview.equals(newPreview)) {
							try {
								qr.update(property.conn, "UPDATE song SET preview=? WHERE path=?", newPreview, pathname);
							} catch (SQLException e) {
								logger.warn("プレビュー音源パス更新時の例外:{} ({})", pathname, e.getMessage());
							}
						}
					}
				}
				if (!update) {
					skipCount++;
					continue;
				}
				BMSModel model = null;
				if (pathname.toLowerCase(java.util.Locale.ROOT).endsWith(".bmson")) {
					if (bmsondecoder == null) {
						bmsondecoder = new BMSONDecoder(BMSModel.LNTYPE_LONGNOTE);
					}
					try {
						Path decodedPath = SongArchives.isVirtualPath(path) ? SongArchives.resolve(path) : path;
						model = bmsondecoder.decode(decodedPath);
						if (model != null && SongArchives.isVirtualPath(path)) {
							model.setChartInformation(new ChartInformation(path, BMSModel.LNTYPE_LONGNOTE, null));
						}
					} catch (Exception e) {
						logger.error("Error while decoding bmson at path: {}{}", pathname, e.getMessage());
					}
				} else if (pathname.toLowerCase(java.util.Locale.ROOT).endsWith(".osu")) {
					if (osudecoder == null) {
						osudecoder = new OSUDecoder(BMSModel.LNTYPE_LONGNOTE);
					}
					try {
						model = osudecoder.decode(path);
					} catch (Exception e) {
						logger.error("Error while decoding osu at path: {}{}", pathname, e.getMessage());
					}
				} else {
					if (bmsdecoder == null) {
						bmsdecoder = new BMSDecoder(BMSModel.LNTYPE_LONGNOTE);
					}
					try {
						if (SongArchives.isVirtualPath(path)) {
							model = bmsdecoder.decode(SongArchives.readEntry(path),
									pathname.toLowerCase(Locale.ROOT).endsWith(".pms"), null);
							if (model != null) {
								model.setChartInformation(new ChartInformation(path, BMSModel.LNTYPE_LONGNOTE, null));
							}
						} else {
							model = bmsdecoder.decode(path);
						}
					} catch (Exception e) {
						logger.error("Error while decoding bms at path: {}{}", pathname, e.getMessage());
					}
				}

				if (model == null) {
					continue;
				}
				try {
					final SongData sd = new SongData(model, txt);
					if (sd.getNotes() != 0 || model.getWavList().length != 0) {
						if (sd.getDifficulty() == 0) {
							final String fulltitle = (sd.getTitle() + sd.getSubtitle()).toLowerCase();
							final String diffname = (sd.getSubtitle()).toLowerCase();
							if (diffname.contains("beginner")) {
								sd.setDifficulty(1);
							} else if (diffname.contains("normal")) {
								sd.setDifficulty(2);
							} else if (diffname.contains("hyper")) {
								sd.setDifficulty(3);
							} else if (diffname.contains("another")) {
								sd.setDifficulty(4);
							} else if (diffname.contains("insane") || diffname.contains("leggendaria")) {
								sd.setDifficulty(5);
							} else {
								if (fulltitle.contains("beginner")) {
									sd.setDifficulty(1);
								} else if (fulltitle.contains("normal")) {
									sd.setDifficulty(2);
								} else if (fulltitle.contains("hyper")) {
									sd.setDifficulty(3);
								} else if (fulltitle.contains("another")) {
									sd.setDifficulty(4);
								} else if (fulltitle.contains("insane") || fulltitle.contains("leggendaria")) {
									sd.setDifficulty(5);
								} else {
									if (sd.getNotes() < 250) {
										sd.setDifficulty(1);
									} else if (sd.getNotes() < 600) {
										sd.setDifficulty(2);
									} else if (sd.getNotes() < 1000) {
										sd.setDifficulty(3);
									} else if (sd.getNotes() < 2000) {
										sd.setDifficulty(4);
									} else {
										sd.setDifficulty(5);
									}
								}
							}
						}
						sd.setPreview(resolvePreview(path, sd.getPreview()));
                        final String tag = property.tags.get(sd.getSha256());
                        final Integer favorite = property.favorites.get(sd.getSha256());

                        for(SongDatabaseAccessorPlugin plugin : plugins) {
                            plugin.update(model, sd);
                        }

                        sd.setTag(tag != null ? tag : "");
                        sd.setPath(pathname);
						String chartFolder = SongUtils.crc32(path.getParent().toString(), bmsroot, root.toString());
						sd.setFolder(chartFolder);
						sd.setParent(physicalArchive != null
								? SongUtils.crc32(this.path.toString(), bmsroot, root.toString())
								: chartParentKey(path));
                        sd.setDate((int) lastModifiedTime);
                        sd.setFavorite(favorite != null ? favorite.intValue() : 0);
                        sd.setAdddate((int) property.updatetime);
                        try {
                            SQLiteSongDatabaseAccessor.this.insert(qr, property.conn, "song", sd);
                        } catch (SQLException e) {
                            e.printStackTrace();
                        }
                        if(property.info != null) {
                            property.info.update(model);
                        }
						newCount++;
                    } else {
                        try {
                            qr.update(property.conn, "DELETE FROM song WHERE path = ?", pathname);
                        } catch (SQLException e) {
                            e.printStackTrace();
                        }
                    }
                }
				catch (Exception e) {
					logger.error("Error while adding db record for chart at path: {}{}", pathname, e.getMessage());
				}
			}
			// ディレクトリ内のファイルに存在しないレコードを削除
			remaining.values().forEach(record -> {
				try {
					qr.update(property.conn, "DELETE FROM song WHERE path = ?", record.getPath());
				} catch (SQLException e) {
					e.printStackTrace();
				}
			});

				return new Pair<>(skipCount, newCount);
			}

			private String chartParentKey(Path chartPath) {
				Path parent = chartPath.getParent().getParent();
				if (parent == null) parent = chartPath.toAbsolutePath().getParent().getParent();
				return parent == null ? "e2977170" : SongUtils.crc32(parent.toString(), bmsroot, root.toString());
			}

			private long getLastModifiedTime(Path chartPath) throws IOException {
				return SongArchives.isVirtualPath(chartPath)
						? lastModifiedTime
						: Files.getLastModifiedTime(chartPath).toMillis() / 1000;
			}

			private String resolvePreview(Path chartPath, String preview) {
				if (preview == null || preview.isEmpty()) {
					String archiveEntry = SongArchives.entryName(chartPath);
					if (archiveEntry != null) {
						PreviewCandidate candidate = archivePreviews.get(
								SongArchives.canonicalKey(archiveDirectory(archiveEntry)));
						return candidate != null ? candidate.selected() : "";
					}
					return previewpath != null ? previewpath : "";
				}
				if (resourceExists(chartPath, preview)) {
					return preview;
				}
				int separator = Math.max(preview.lastIndexOf('/'), preview.lastIndexOf('\\'));
				int extension = preview.lastIndexOf('.');
				if (extension <= separator) {
					return preview;
				}
				String baseName = preview.substring(0, extension);
				for (String fallbackExtension : List.of(".ogg", ".mp3", ".flac")) {
					String fallback = baseName + fallbackExtension;
					if (resourceExists(chartPath, fallback)) {
						return fallback;
					}
				}
				return preview;
			}

			private boolean resourceExists(Path chartPath, String relativePath) {
				try {
					Path candidate = chartPath.getParent().resolve(relativePath).normalize();
					String archiveEntry = SongArchives.entryName(candidate);
					return archiveEntry != null
							? archiveEntries.contains(SongArchives.canonicalKey(archiveEntry))
							: Files.isRegularFile(candidate);
				} catch (IllegalArgumentException e) {
					return false;
				}
			}

			private long getLastModifiedTime() throws IOException {
				return physicalArchive != null
						? lastModifiedTime
						: Files.getLastModifiedTime(path).toMillis() / 1000;
			}

			private boolean isPreviewFile(String filename) {
				return (filename.startsWith("preview") || filename.startsWith("_preview"))
						&& (filename.endsWith(".wav") || filename.endsWith(".ogg")
								|| filename.endsWith(".mp3") || filename.endsWith(".flac"));
			}

			private boolean isArchiveChartFile(String filename) {
				return filename.endsWith(".bms") || filename.endsWith(".bme")
						|| filename.endsWith(".bml") || filename.endsWith(".pms")
						|| filename.endsWith(".bmson");
			}

			private String archiveDirectory(String entry) {
				int separator = entry.lastIndexOf('/');
				return separator >= 0 ? entry.substring(0, separator) : "";
			}

			private class PreviewCandidate {
				private String manual;
				private String auto;

				private String selected() {
					return manual != null ? manual : auto != null ? auto : "";
				}
			}
		}
	
	private static class SongDatabaseUpdaterProperty {
		private boolean rebuild;
		private final Set<Path> visited = java.util.concurrent.ConcurrentHashMap.newKeySet();
		private final Map<String, String> tags = new HashMap<String, String>();
		private final Map<String, Integer> favorites = new HashMap<String, Integer>();
		private final SongInformationAccessor info;
		private final long updatetime;
		private SongDatabaseUpdateListener listener;
		private Connection conn;

		public SongDatabaseUpdaterProperty(long updatetime, SongInformationAccessor info, SongDatabaseUpdateListener listener) {
			this.updatetime = updatetime;
			this.info = info;
			this.listener = listener;
		}
	}
	
	public static interface SongDatabaseAccessorPlugin {
		
		public void update(BMSModel model, SongData song);
	}
}
