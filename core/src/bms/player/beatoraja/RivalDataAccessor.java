package bms.player.beatoraja;

import java.io.File;
import java.nio.file.*;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.stream.Stream;

import com.badlogic.gdx.utils.Array;

import bms.player.beatoraja.ScoreDatabaseAccessor.ScoreDataCollector;
import bms.player.beatoraja.external.ScoreDataImporter;
import bms.player.beatoraja.ir.*;
import bms.player.beatoraja.select.ScoreDataCache;
import bms.player.beatoraja.song.SongData;

/**
 * ライバルデータ管理用
 * 
 * @author exch
 */
public final class RivalDataAccessor {
	private static final Logger logger = LoggerFactory.getLogger(RivalDataAccessor.class);

	// Publish the identity, cache and writable IR database as one snapshot.
	private record Rival(PlayerInformation info, ScoreDataCache cache, ScoreDatabaseAccessor onlineDatabase) {}
	private volatile Rival[] entries = new Rival[0];

	/**
	 * ライバル情報を取得する
	 * 
	 * @param index インデックス
	 * @return ライバル情報
	 */
	public PlayerInformation getRivalInformation(int index) {
		Rival[] snapshot = entries;
		return index >= 0 && index < snapshot.length ? snapshot[index].info() : null;
	}
	
	/**
	 * ライバルスコアデータキャッシュを取得する
	 * 
	 * @param index インデックス
	 * @return ライバルスコアデータキャッシュ
	 */
	public ScoreDataCache getRivalScoreDataCache(int index) {
		Rival[] snapshot = entries;
		return index >= 0 && index < snapshot.length ? snapshot[index].cache() : null;
	}
	
	/**
	 * ライバル数を取得する
	 * 
	 * @return ライバル数
	 */
	public int getRivalCount() {
		return entries.length;
	}

	public void updateAllRivalsScores(IRScoreData[] scores, SongData song, int lnmode) {
		if (scores == null || song == null) {
			return;
		}
		for (Rival rival : entries) {
			// Local imports may belong to a different IR with an identical display name.
			if (rival.onlineDatabase() == null) continue;
			IRScoreData score = findRivalScore(scores, rival.info().getName());
			if (score == null) {
				continue;
			}
			updateRivalScore(score, rival.onlineDatabase(), rival.cache(), song, lnmode);
		}
	}

	static void updateRivalScore(IRScoreData score, ScoreDatabaseAccessor database,
			ScoreDataCache cache, SongData song, int lnmode) {
		database.setScoreData(score.convertToScoreData());
		cache.update(song, lnmode);
	}

	static IRScoreData findRivalScore(IRScoreData[] scores, String playerName) {
		if (scores == null || playerName == null) {
			return null;
		}
		return Stream.of(scores)
				.filter(Objects::nonNull)
				.filter(score -> playerName.equals(score.player))
				.findFirst()
				.orElse(null);
	}

	public void update(MainController main) {
		if(main.getIRStatus().length > 0) {
			if(main.getIRStatus()[0].config.isImportscore()) {
				main.getIRStatus()[0].config.setImportscore(false);
				try {
					IRResponse<IRScoreData[]> scores = main.getIRStatus()[0].connection.getPlayData(main.getIRStatus()[0].player, null);
					if(scores.isSucceeded()) {
						ScoreDataImporter scoreimport = new ScoreDataImporter(new ScoreDatabaseAccessor(main.getConfig().getPlayerpath() + File.separatorChar + main.getConfig().getPlayername() + File.separatorChar + "score.db"));
						scoreimport.importScores(convert(scores.getData()), main.getIRStatus()[0].config.getIrname());

						logger.info("IRからのスコアインポート完了");
					} else {
						logger.warn("IRからのスコアインポート失敗 : {}", scores.getMessage());
					}					
				} catch (Throwable e) {
					e.printStackTrace();
				}
			}
		}
		updateRivals(main.getIRStatus().length == 0 ? null : main.getIRStatus()[0], Paths.get("rival"));
	}

	void updateRivals(MainController.IRStatus status, Path directory) {
		IRPlayerData[] players = new IRPlayerData[0];
		if (status != null && status.config.isImportrival()) {
			try {
				IRResponse<IRPlayerData[]> response = status.connection.getRivals();
				if (response.isSucceeded() && response.getData() != null) {
					players = response.getData();
				} else {
					logger.warn("IR rival list unavailable, using local databases");
				}
			} catch (RuntimeException e) {
				logger.warn("IR rival request failed, using local databases", e);
			}
		}
		try {
			// ライバルスコアデータベース作成
			// TODO 別のクラスに移動
			if (players.length == 0 && !Files.isDirectory(directory)) return;
			Files.createDirectories(directory);

			// ライバルキャッシュ作成
			Array<Rival> loaded = new Array<>();
			var onlinePaths = new java.util.HashSet<Path>();

			if(status != null && status.config.isImportrival()) {
				for(IRPlayerData irplayer : players) {
					final PlayerInformation rival = new PlayerInformation();
					rival.setId(irplayer.id);
					rival.setName(irplayer.name);
					rival.setRank(irplayer.rank);
					Path onlinePath = directory.resolve(status.config.getIrname() + rival.getId() + ".db");
					if (!onlinePaths.add(onlinePath)) continue;
					final ScoreDatabaseAccessor scoredb = new ScoreDatabaseAccessor(onlinePath.toString());
					scoredb.createTable();
					scoredb.setInformation(rival);
					ScoreDataCache rivalcache = new ScoreDataCache() {

						@Override
						protected ScoreData readScoreDatasFromSource(SongData song, int lnmode) {
							return scoredb.getScoreData(song.getSha256(), song.hasAnyLongNote() ? lnmode : 0);
						}

						protected void readScoreDatasFromSource(ScoreDataCollector collector, SongData[] songs, int lnmode) {
							scoredb.getScoreDatas(collector,songs, lnmode);
						}
					};

					loaded.add(new Rival(rival, rivalcache, scoredb));
					new Thread(() -> {
						IRResponse<IRScoreData[]> scores = status.connection.getPlayData(irplayer, null);
						if(scores.isSucceeded()) {
							scoredb.setScoreData(convert(scores.getData()));
							rivalcache.clear();
							logger.info("IRからのライバルスコア取得完了 : {}", rival.getName());
						} else {
							logger.warn("IRからのライバルスコア取得失敗 : {}", scores.getMessage());
						}
					}).start();
				}
			}

			try (DirectoryStream<Path> paths = Files.newDirectoryStream(directory)) {
				for (Path p : paths) {
					if (onlinePaths.contains(p)) {
						continue;
					}

					if(Files.isRegularFile(p) && p.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".db")) {
						final ScoreDatabaseAccessor scoredb = new ScoreDatabaseAccessor(p.toString());
						PlayerInformation info = scoredb.getInformation();
						if(info != null) {
							loaded.add(new Rival(info, new ScoreDataCache() {

								@Override
								protected ScoreData readScoreDatasFromSource(SongData song, int lnmode) {
									return scoredb.getScoreData(song.getSha256(), song.hasAnyLongNote() ? lnmode : 0);
								}

								protected void readScoreDatasFromSource(ScoreDataCollector collector, SongData[] songs, int lnmode) {
									scoredb.getScoreDatas((song, score) -> {
										if(score != null) {
											score.setPlayer(info.getName());
										}
										collector.collect(song, score);
									},songs, lnmode);
								}
							}, null));
							logger.info("ローカルに保存されているライバルスコア取得完了 : {}", info.getName());
						}
					}
				}
			} catch (Exception e) {
				logger.warn("Failed to read local rivals", e);
			}
			if (loaded.size == 0 && entries.length != 0) return;
			entries = loaded.toArray(Rival.class);
		} catch (Exception e) {
			logger.warn("Failed to refresh rivals", e);
		}
	}

	private ScoreData[] convert(IRScoreData[] irscores) {
		return Stream.of(irscores).map(IRScoreData::convertToScoreData).toArray(ScoreData[]::new);
	}
}
