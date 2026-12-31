package bms.player.beatoraja;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import bms.player.beatoraja.ir.IRScoreData;
import bms.player.beatoraja.ir.IRConnection;
import bms.player.beatoraja.ir.IRPlayerData;
import bms.player.beatoraja.ir.IRResponse;
import bms.player.beatoraja.select.ScoreDataCache;
import bms.player.beatoraja.song.SongData;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RivalDataAccessorTest {
	@TempDir
	Path temporaryDirectory;

	private record Response<T>(boolean success, T data) implements IRResponse<T> {
		public boolean isSucceeded() { return success; }
		public String getMessage() { return "fixture"; }
		public T getData() { return data; }
	}

	@Test
	void offlineRefreshReadsLocalRivalsOnce() throws Exception {
		var db = new ScoreDatabaseAccessor(temporaryDirectory.resolve("local.DB").toString());
		db.createTable();
		var info = new PlayerInformation();
		info.setId("42");
		info.setName("Local");
		info.setRank("");
		db.setInformation(info);
		var rivals = new RivalDataAccessor();
		rivals.updateRivals(null, temporaryDirectory);
		rivals.updateRivals(null, temporaryDirectory);
		assertEquals(1, rivals.getRivalCount());
		assertEquals("Local", rivals.getRivalInformation(0).getName());
		SongData song = new SongData();
		song.setSha256("a".repeat(64));
		ScoreData online = new ScoreData();
		online.setSha256(song.getSha256());
		online.setPlayer("Local");
		online.setNotes(1);
		online.setPassnotes(1);
		online.setEpg(1);
		online.setClear(ClearType.Normal.id);
		rivals.updateAllRivalsScores(new IRScoreData[]{new IRScoreData(online)}, song, 0);
		assertNull(db.getScoreData(song.getSha256(), 0));
		rivals.updateRivals(null, temporaryDirectory.resolve("offline"));
		assertEquals(1, rivals.getRivalCount());

		// A later IR login may return a different rival with the same display name.
		var remote = new IRPlayerData("99", "Local", "");
		var connection = (IRConnection) java.lang.reflect.Proxy.newProxyInstance(
				IRConnection.class.getClassLoader(), new Class<?>[]{IRConnection.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getRivals" -> new Response<>(true, new IRPlayerData[]{remote});
					case "getPlayData" -> new Response<IRScoreData[]>(false, null);
					default -> null;
				});
		IRConfig config = new IRConfig();
		config.setIrname("fixture");
		config.setImportrival(true);
		rivals.updateRivals(new MainController.IRStatus(config, connection, null), temporaryDirectory);
		assertEquals(2, rivals.getRivalCount());
		assertEquals("99", rivals.getRivalInformation(0).getId());
		assertNull(rivals.getRivalScoreDataCache(0).readScoreData(song, 0));
		rivals.updateAllRivalsScores(new IRScoreData[]{new IRScoreData(online)}, song, 0);
		assertEquals(2, rivals.getRivalScoreDataCache(0).readScoreData(song, 0).getExscore());
		assertNull(db.getScoreData(song.getSha256(), 0));
	}

    @Test
    void rankingResponseMatchesOnlyTheNamedRival() {
        ScoreData alice = new ScoreData();
        alice.setPlayer("Alice");
        alice.setEpg(100);
        ScoreData bob = new ScoreData();
        bob.setPlayer("Bob");
        bob.setEpg(200);
        IRScoreData[] scores = {new IRScoreData(alice), new IRScoreData(bob)};

        assertEquals(
                400,
                RivalDataAccessor.findRivalScore(scores, "Bob").getExscore()
        );
        assertNull(RivalDataAccessor.findRivalScore(scores, "Carol"));
    }

	@Test
	void updatesTheBackingDatabaseBeforeRefreshingTheCache() throws Exception {
		String hash = "a".repeat(64);
		ScoreDatabaseAccessor database = new ScoreDatabaseAccessor(
				temporaryDirectory.resolve("rival.db").toString()
		);
		database.createTable();
		SongData song = new SongData();
		song.setSha256(hash);
		ScoreDataCache cache = new ScoreDataCache() {
			@Override
			protected ScoreData readScoreDatasFromSource(SongData target, int lnmode) {
				return database.getScoreData(target.getSha256(), lnmode);
			}

			@Override
			protected void readScoreDatasFromSource(
					ScoreDatabaseAccessor.ScoreDataCollector collector,
					SongData[] songs,
					int lnmode
			) {
				database.getScoreDatas(collector, songs, lnmode);
			}
		};
		ScoreData score = new ScoreData();
		score.setSha256(hash);
		score.setMode(0);
		score.setPlayer("Alice");
		score.setClear(ClearType.Normal.id);
		score.setEpg(123);
		score.setNotes(123);
		score.setPassnotes(123);
		score.setMinbp(0);

		RivalDataAccessor.updateRivalScore(
				new IRScoreData(score), database, cache, song, 0
		);

		assertEquals(246, cache.readScoreData(song, 0).getExscore());
	}
}
