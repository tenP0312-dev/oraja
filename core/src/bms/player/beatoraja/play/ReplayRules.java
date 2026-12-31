package bms.player.beatoraja.play;

import bms.player.beatoraja.PlayerConfig;
import bms.player.beatoraja.ReplayData;

/** A local replay override, never copied back into PlayerConfig. */
record ReplayRules(JudgeAlgorithm algorithm, int shift, int bottom, int gauge) {
	static ReplayRules read(ReplayData data) {
		if (data == null || JudgeAlgorithm.getIndex(data.bmsirJudgeAlgorithm) < 0
				|| data.bmsirGaugeAutoShift < PlayerConfig.GAUGEAUTOSHIFT_NONE
				|| data.bmsirGaugeAutoShift > PlayerConfig.GAUGEAUTOSHIFT_SELECT_TO_UNDER
				|| data.bmsirBottomGauge < GrooveGauge.ASSISTEASY || data.bmsirBottomGauge > GrooveGauge.HAZARD
				|| data.gauge < GrooveGauge.ASSISTEASY || data.gauge > GrooveGauge.HAZARD) {
			return null;
		}
		return new ReplayRules(JudgeAlgorithm.valueOf(data.bmsirJudgeAlgorithm),
				data.bmsirGaugeAutoShift, data.bmsirBottomGauge, data.gauge);
	}
}
