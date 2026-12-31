package bms.player.beatoraja.select;

import bms.player.beatoraja.ScoreData;
import bms.player.beatoraja.BMSIRLongNoteMode;
import bms.player.beatoraja.ScoreDatabaseAccessor.ScoreDataCollector;
import bms.player.beatoraja.song.SongData;
import com.badlogic.gdx.utils.*;

/**
 * スコアデータのキャッシュ
 *
 * @author exch
 */
public abstract class ScoreDataCache {

    // TODO ResourcePoolベースに移行する

    /**
     * スコアデータのキャッシュ
     */
    // null is a cached miss. Protect both containsKey/get and multi-mode invalidation
    // with one lock, but never call the database or a collector while holding it.
    private final ObjectMap<String, ScoreData>[] scorecache = new ObjectMap[8];
    private long generation;

    public ScoreDataCache() {
        for (int i = 0; i < scorecache.length; i++) scorecache[i] = new ObjectMap<>(2000);
    }

    private static String key(SongData song) {
        return bms.player.beatoraja.BMSIRParserCompatibility.storageHash(song, song.getSha256());
    }

    public ScoreData readScoreData(SongData song, int lnmode) {
        int index = cacheIndex(song, lnmode);
        String hash = key(song);
        long version;
        synchronized (scorecache) {
            if (scorecache[index].containsKey(hash)) return scorecache[index].get(hash);
            version = generation;
        }
        ScoreData score = compatibleParserScore(song, readScoreDatasFromSource(song, lnmode));
        return publish(index, hash, score, version);
    }

    private ScoreData publish(int index, String hash, ScoreData score, long version) {
        synchronized (scorecache) {
            if (generation == version) scorecache[index].put(hash, score);
            else if (scorecache[index].containsKey(hash)) return scorecache[index].get(hash);
            return score;
        }
    }

    public void readScoreDatas(ScoreDataCollector collector, SongData[] songs, int lnmode) {
        Array<SongData> missing = new Array<>();
        final long version;
        synchronized (scorecache) { version = generation; }
        for (SongData song : songs) {
            int index = cacheIndex(song, lnmode);
            String hash = key(song);
            ScoreData score;
            synchronized (scorecache) {
                if (!scorecache[index].containsKey(hash)) {
                    missing.add(song);
                    continue;
                }
                score = scorecache[index].get(hash);
            }
            collector.collect(song, score);
        }
        if (missing.size == 0) return;
        readScoreDatasFromSource((song, score) -> {
            ScoreData value = publish(cacheIndex(song, lnmode), key(song),
                    compatibleParserScore(song, score), version);
            collector.collect(song, value);
        }, missing.toArray(SongData.class), lnmode);
    }

    boolean existsScoreDataCache(SongData song, int lnmode) {
        int index = cacheIndex(song, lnmode);
        String hash = key(song);
        synchronized (scorecache) { return scorecache[index].containsKey(hash); }
    }

    public void clear() {
        synchronized (scorecache) {
            generation++;
            for (ObjectMap<?, ?> cache : scorecache) cache.clear();
        }
    }

    public void update(SongData song, int lnmode) {
        String hash = key(song);
        synchronized (scorecache) {
            generation++;
            for (ObjectMap<String, ScoreData> cache : scorecache) cache.remove(hash);
        }
        readScoreData(song, lnmode);
    }

    private static ScoreData compatibleParserScore(SongData song, ScoreData score) {
        return score != null && bms.player.beatoraja.BMSIRParserCompatibility.affected(song)
                && !song.hasAnyLongNote() && score.getNotes() != song.getNotes() ? null : score;
    }

    protected boolean isForcedLn() { return false; }

    private int cacheIndex(SongData song, int lnmode) {
        return (song.hasAnyLongNote() ? lnmode : 3)
                + (isForcedLn() && BMSIRLongNoteMode.separatesScore(song) ? 4 : 0);
    }

    protected abstract ScoreData readScoreDatasFromSource(SongData songs, int lnmode);

    protected abstract void readScoreDatasFromSource(ScoreDataCollector collector, SongData[] songs, int lnmode);
}
