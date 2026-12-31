package bms.player.beatoraja.result;

import bms.model.BMSModel;
import bms.player.beatoraja.BMSPlayerMode;
import bms.player.beatoraja.song.SongData;
import bms.model.ChartInformation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BMSIRTestPlayResultPolicyTest {
    @Test void onlyNormalCoursesCanIncrementStoredPlayCounts() {
        assertTrue(CourseResult.canWriteScore(true, BMSPlayerMode.PLAY));
        assertFalse(CourseResult.canWriteScore(false, BMSPlayerMode.PLAY));
        assertFalse(CourseResult.canWriteScore(true, BMSPlayerMode.REPLAY_1));
        assertFalse(CourseResult.canWriteScore(true, BMSPlayerMode.AUTOPLAY));
        assertFalse(CourseResult.canWriteScore(true, BMSPlayerMode.PRACTICE));
    }

    @Test void delayedRankingRefreshRejectsReboundSongAndPlayer() {
        SongData song = new SongData();
        song.setSha256("first");
        assertTrue(MusicResult.canRefresh(song, "first", "alice", "alice"));
        assertFalse(MusicResult.canRefresh(song, "first", "alice", "bob"));
        song.setSha256("second");
        assertFalse(MusicResult.canRefresh(song, "first", "alice", "alice"));
    }

    @Test void convertedTrialIsDisposableOutsideWorkFolders() {
        BMSModel chart = model("/songs/released/chart.bms");
        chart.getValues().put(bms.player.beatoraja.pattern.BMSIRSevenToNineModifier.MODEL_PREVIEW, "1");
        assertFalse(MusicResult.shouldPersistScore(chart, ""));
    }
    @Test
    void singleResultPersistsOnlyOutsideTheConfiguredWorkFolder() {
        assertTrue(MusicResult.shouldPersistScore(
                model("/songs/released/chart.bms"), "/songs/authoring"));
        assertFalse(MusicResult.shouldPersistScore(
                model("/songs/authoring/work/chart.bms"), "/songs/authoring"));
    }

    @Test
    void courseResultIsDisposableWhenAnyChartIsInTheReservedFolder() {
        BMSModel normal = model("/songs/released/chart.bms");
        BMSModel test = model("/songs/authoring/work/chart.bms");

        assertTrue(CourseResult.shouldPersistScore(
                new BMSModel[]{normal}, "/songs/authoring"));
        assertFalse(CourseResult.shouldPersistScore(
                new BMSModel[]{normal, test}, "/songs/authoring"));
    }

    private static BMSModel model(String path) {
        BMSModel model = new BMSModel();
        model.setChartInformation(new ChartInformation(Path.of(path), 0, null));
        return model;
    }
}
