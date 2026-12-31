package bms.player.beatoraja.play;

import bms.player.beatoraja.ReplayData;
import com.badlogic.gdx.utils.Json;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReplayRulesTest {
	@Test void onlyRestoreCompleteValidRules() {
		Json json = new Json();
		var replay = json.fromJson(ReplayData.class, "{gauge:2}");
		assertNull(ReplayRules.read(replay));
		replay.bmsirJudgeAlgorithm = "Combo";
		replay.bmsirGaugeAutoShift = 4;
		replay.bmsirBottomGauge = 1;
		assertEquals(new ReplayRules(JudgeAlgorithm.Combo, 4, 1, 2),
				ReplayRules.read(json.fromJson(ReplayData.class, json.toJson(replay))));
		replay.bmsirGaugeAutoShift = 99;
		assertNull(ReplayRules.read(replay));
		replay.bmsirGaugeAutoShift = 0;
		replay.bmsirJudgeAlgorithm = "unknown";
		assertNull(ReplayRules.read(replay));
	}
}
