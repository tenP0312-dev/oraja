package bms.player.beatoraja;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.StreamUtils;
import com.badlogic.gdx.utils.StreamUtils.OptimizedByteArrayOutputStream;

import bms.player.beatoraja.input.KeyInputLog;
import bms.player.beatoraja.pattern.PatternModifyLog;
import bms.player.beatoraja.arena.bmsir.BMSIRManiacSettings;

/**
 * リプレイデータ。キー入力ログ、譜面変更情報、ゲージ種類を含む
 * 
 * @author exch
 */
public final class ReplayData implements Validatable {
	private static final long RANDOM_SEED_BASE = 65536L * 256L;

	/**
	 * プレイヤー名
	 */
	public String player;
	/**
	 * 楽曲のSHA-256
 	 */
	public String sha256;
	/**
	 * モード
	 */
	public int mode;
    /** Missing in old files means the historical BMS parser, never an inferred migration. */
    public int bmsirParserRevision = 1;
	/** Missing in older replays: retain the chart-authored LN interpretation. */
	public boolean bmsirForcedLongNotes;
	/**
	 * キー入力ログ
	 */
	public KeyInputLog[] keylog = KeyInputLog.EMPTYARRAY;
	
	public String keyinput;
	/**
	 * ゲージの種類
	 */
	public int gauge;
	public String bmsirJudgeAlgorithm;
	public int bmsirGaugeAutoShift = -1;
	public int bmsirBottomGauge = -1;
	/** Single-song Dan start percentage; zero preserves legacy replay behavior. */
	public int bmsirCourseGaugeInitialValue;
	/**
	 * 譜面オプションによる変更ログ。旧データとの互換性維持用
	 */
	public PatternModifyLog[] pattern;
	public int[][] laneShufflePattern;
	/**
	 * ランダムシーケンスを含むbmsの場合、選択されたRANDOM番号
	 */
	public int[] rand = new int[0];
	/**
	 * プレイ日時(unixtime)
	 */
	public long date = 0;
	/**
	 * 7to9配置
	 */
	public int sevenToNinePattern = 0;
	/**
	 * 譜面オプション
	 */
	public int randomoption = 0;
	
	public long randomoptionseed = -1;
	/**
	 * 譜面オプション(2P)
	 */
	public int randomoption2 = 0;
	
	public long randomoption2seed = -1;

	/**
	 * ScoreDataの結合RANDOM seedを片側ごとに展開する。
	 * 欠損値は両側とも-1のままにし、DPの2P側だけseed 0に見えることを防ぐ。
	 */
	public void setRandomOptionSeeds(long packedSeed) {
		if (packedSeed < 0) {
			randomoptionseed = -1;
			randomoption2seed = -1;
			return;
		}
		randomoptionseed = packedSeed % RANDOM_SEED_BASE;
		randomoption2seed = packedSeed / RANDOM_SEED_BASE;
	}
	/**
	 * DP用オプション
	 */
	public int doubleoption = 0;
	/**
	 * LR2ワンバスで固定した配置先レーン。未使用・旧リプレイは-1。
	 */
	public int oneBassTarget = -1;
	public int oneBassTarget2 = -1;
	public BMSIRManiacSettings bmsirManiacSettings;
	public int bmsirAddNotesPlacementVersion = 1;
	public int bmsirNantokaJudgeVersion = 1;
	public int[] bmsirNantokaInitialHeldKeys = new int[0];
	public String bmsirManiacVirtualChartId;
	public long bmsirManiacGenerationSeed;
	public int bmsirManiacAlgorithmVersion;
	public String bmsirManiacPlacementHash;
	/**
	 * プレイコンフィグ
	 */
	public PlayConfig config;
    public int laneStateVersion;
    public ReplayLaneState[] laneStates;
	
	public void shrink() {
		if (keylog.length == 0) return;
		try {
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			OutputStream base64 = Base64.getUrlEncoder().wrap(output);
			OutputStream gzip = new GZIPOutputStream(base64);
			ByteBuffer keyinputdata = ByteBuffer.allocate(keylog.length * 9).order(ByteOrder.LITTLE_ENDIAN);
			for (KeyInputLog log : keylog) {
				keyinputdata.put((byte)((log.getKeycode() + 1) * (log.isPressed() ? 1 : -1)));
				keyinputdata.putLong(log.getTime());
			}
			StreamUtils.copyStream(new ByteArrayInputStream(keyinputdata.array()), gzip);
			gzip.close();
			keyinput = output.toString();
			keylog = KeyInputLog.EMPTYARRAY;
 		} catch (IOException e) {
		}
	}

	@Override
	public boolean validate() {
		if (bmsirForcedLongNotes && (mode < 0 || mode > 2)) return false;
        if (bmsirParserRevision < 1 || bmsirParserRevision > BMSIRParserCompatibility.CURRENT_REVISION) return false;
		if (keyinput != null) {
			try {
				InputStream input = new ByteArrayInputStream(keyinput.getBytes());
				InputStream base64 = Base64.getUrlDecoder().wrap(input);
				GZIPInputStream gzip = new GZIPInputStream(base64);
				OptimizedByteArrayOutputStream output = new OptimizedByteArrayOutputStream(keyinput.length());
				StreamUtils.copyStream(gzip, output);
				ByteBuffer keyinputdata = ByteBuffer.wrap(output.getBuffer()).order(ByteOrder.LITTLE_ENDIAN);
				keyinputdata.limit(output.size());
				Array<KeyInputLog> keylogarray = new Array<KeyInputLog>(output.size() / 9);
				while(keyinputdata.remaining() >= 9) {
					final byte keycode = keyinputdata.get();
					final long time = keyinputdata.getLong();
					keylogarray.add(new KeyInputLog(time, Math.abs((int)keycode)  - 1, keycode >= 0));
//					System.out.println(time + " - " + (Math.abs((int)keycode) - 1) + " : " + (keycode >= 0));
				}
				keylog = keylogarray.toArray(KeyInputLog.class);
				gzip.close();
			} catch (IOException e) {
			}
			keyinput = null;
		}

		keylog = keylog != null ? Validatable.removeInvalidElements(keylog) : KeyInputLog.EMPTYARRAY;
		pattern = pattern != null ? Validatable.removeInvalidElements(pattern) : null;
		if (bmsirManiacSettings != null) {
			if (bmsirAddNotesPlacementVersion != 1
					&& bmsirAddNotesPlacementVersion != BMSIRManiacSettings.ADD_NOTES_PLACEMENT_VERSION) {
				return false;
			}
			bmsirManiacSettings.setAddNotesPlacementVersion(bmsirAddNotesPlacementVersion);
			if (bmsirNantokaJudgeVersion != 1
					&& bmsirNantokaJudgeVersion != BMSIRManiacSettings.NANTOKA_JUDGE_VERSION) return false;
			bmsirManiacSettings.setNantokaJudgeVersion(bmsirNantokaJudgeVersion);
			bmsirManiacSettings.validate();
			if (bmsirManiacAlgorithmVersion
					!= bms.player.beatoraja.arena.bmsir.BMSIRManiacSettings.ALGORITHM_VERSION) {
				return false;
			}
		}
        if (laneStateVersion != 1) laneStates = null;
        if (laneStates != null) {
            java.util.ArrayList<ReplayLaneState> valid = new java.util.ArrayList<>();
            long previous = -1;
            for (ReplayLaneState state : laneStates) {
                if (state != null && state.valid() && state.time >= previous
                        && valid.size() < bms.player.beatoraja.play.ReplayLaneTimeline.MAX_EVENTS) {
                    valid.add(state);
                    previous = state.time;
                }
            }
            laneStates = valid.toArray(ReplayLaneState[]::new);
        }
		return keylog.length > 0;
	}
}
