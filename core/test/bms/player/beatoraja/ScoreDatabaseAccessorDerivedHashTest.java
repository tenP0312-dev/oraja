package bms.player.beatoraja;

import bms.player.beatoraja.song.SongData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ScoreDatabaseAccessorDerivedHashTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void importDoesNotReplaceAnUnreadablePersonalBest() throws Exception {
        Path file = temporaryDirectory.resolve("score.db");
        ScoreDatabaseAccessor db = new ScoreDatabaseAccessor(file.toString());
        db.createTable();
        db.setScoreData(score("existing", 0, 5));
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
             var sql = connection.createStatement()) {
            sql.executeUpdate("UPDATE score SET notes=0 WHERE sha256='existing'");
            new bms.player.beatoraja.external.ScoreDataImporter(db).importScores(
                    new ScoreData[]{score("existing", 0, 3), score("new", 0, 4)}, "LR2");
            try (var row = sql.executeQuery("SELECT clear, notes FROM score WHERE sha256='existing'")) {
                assertEquals(5, row.getInt("clear"));
                assertEquals(0, row.getInt("notes"));
            }
            assertEquals(4, db.getScoreData("new", 0).getClear());
        }
    }

    @Test
    void readsDerivedKeysInOneBatchAndFallsBackToModeZero() throws Exception {
        ScoreDatabaseAccessor database = new ScoreDatabaseAccessor(
                temporaryDirectory.resolve("score.db").toString()
        );
        database.createTable();
        database.setScoreData(score("derived-a", 2, 3));
        database.setScoreData(score("derived-b", 0, 5));

        SongData first = song("base-a", true);
        SongData second = song("base-b", true);
        SongData missing = song("base-c", false);
        Map<SongData, ScoreData> loaded = new IdentityHashMap<>();

        database.getScoreDatasByHash(
                loaded::put,
                new SongData[]{first, second, missing},
                2,
                song -> "derived-" + song.getSha256().substring("base-".length()),
                true
        );

        assertEquals(3, loaded.get(first).getClear());
        assertEquals(5, loaded.get(second).getClear());
        assertNull(loaded.get(missing));
    }

    private static ScoreData score(String hash, int mode, int clear) {
        ScoreData score = new ScoreData();
        score.setSha256(hash);
        score.setMode(mode);
        score.setClear(clear);
        score.setNotes(1);
        score.setPassnotes(1);
        score.setMinbp(0);
        return score;
    }

    private static SongData song(String hash, boolean undefinedLongNote) {
        SongData song = new SongData();
        song.setSha256(hash);
        if (undefinedLongNote) {
            song.setFeature(SongData.FEATURE_UNDEFINEDLN);
        }
        return song;
    }
}
