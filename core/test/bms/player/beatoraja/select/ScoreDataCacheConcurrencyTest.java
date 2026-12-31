package bms.player.beatoraja.select;

import bms.player.beatoraja.ScoreData;
import bms.player.beatoraja.ScoreDatabaseAccessor.ScoreDataCollector;
import bms.player.beatoraja.song.SongData;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScoreDataCacheConcurrencyTest {
    @Test void staleBatchCannotOverwriteAnUpdatedScore() throws Exception {
        SongData song = new SongData();
        song.setSha256("chart");
        var loading = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        ScoreData fresh = new ScoreData();
        ScoreDataCache cache = new ScoreDataCache() {
            protected ScoreData readScoreDatasFromSource(SongData s, int mode) { return fresh; }
            protected void readScoreDatasFromSource(ScoreDataCollector sink, SongData[] songs, int mode) {
                loading.countDown();
                try {
                    assertTrue(resume.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) { throw new AssertionError(e); }
                sink.collect(song, null);
            }
        };
        var worker = Executors.newSingleThreadExecutor();
        try {
            var read = worker.submit(() -> cache.readScoreDatas((s, value) -> {}, new SongData[]{song}, 0));
            assertTrue(loading.await(5, TimeUnit.SECONDS));
            cache.update(song, 0);
            resume.countDown();
            read.get(5, TimeUnit.SECONDS);
            assertSame(fresh, cache.readScoreData(song, 0));
        } finally {
            resume.countDown();
            worker.shutdownNow();
        }
    }
}
