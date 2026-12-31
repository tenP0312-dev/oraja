package bms.player.beatoraja.result;

import bms.player.beatoraja.play.NantokaManiaRules;

import static bms.player.beatoraja.ClearType.*;
import static bms.player.beatoraja.modmenu.FreqTrainerMenu.*;
import static bms.player.beatoraja.skin.SkinProperty.*;
import static bms.player.beatoraja.SystemSoundManager.SoundType.*;

import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import bms.player.beatoraja.input.KeyCommand;
import bms.player.beatoraja.input.KeyBoardInputProcesseor.ControlKeys;

import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.FloatArray;

import bms.model.*;
import bms.player.beatoraja.*;
import bms.player.beatoraja.MainController.IRStatus;
import bms.player.beatoraja.MainController.IRSendStatus;
import bms.player.beatoraja.input.BMSPlayerInputProcessor;
import bms.player.beatoraja.arena.bmsir.BMSIRArenaClient;
import bms.player.beatoraja.arena.bmsir.BMSIRManiacApiClient;
import bms.player.beatoraja.arena.bmsir.BMSIRManiacPlayContext;
import bms.player.beatoraja.arena.bmsir.BMSIROrajaHelperBridge;
import bms.player.beatoraja.bmsir.BMSIRTestPlayFolder;
import bms.player.beatoraja.song.SongData;
import bms.player.beatoraja.ir.*;
import bms.player.beatoraja.play.GrooveGauge;
import bms.player.beatoraja.skin.SkinType;
import bms.player.beatoraja.skin.property.EventFactory.EventType;

/**
 * リザルト
 *
 * @author exch
 */
public class MusicResult extends AbstractResult {
	private static final Logger logger = LoggerFactory.getLogger(MusicResult.class);

	static boolean shouldPersistScore(BMSModel model, String workDirectory) {
		return !bms.player.beatoraja.pattern.BMSIRSevenToNineModifier.isApplied(model)
				&& !bms.player.beatoraja.nonstop.MixRuntime.isMix(model)
				&& !BMSIRTestPlayFolder.contains(model, workDirectory);
	}

	private ResultKeyProperty property;
	private Mode selectedModeBeforeResult;
	private Mode inputModeBeforeResult;
	private boolean resultInputModeChanged;
	private boolean resultInputModeRestored;

	public MusicResult(MainController main) {
		super(main);
	}

	/** Constructor for an isolated Skin Select preview. */
	protected MusicResult(MainController main, PlayerResource resource) {
		super(main, resource);
	}

	public void create() {
		BMSIROrajaHelperBridge.publishScene("result");
		for(int i = 0;i < REPLAY_SIZE;i++) {
			saveReplay[i] = main.getPlayDataAccessor().existsReplayData(resource.getBMSModel(),
					resource.getPlayerConfig().getLnmode(), i) ? ReplayStatus.EXIST : ReplayStatus.NOT_EXIST ;			
		}

		inputModeBeforeResult = resource.getBMSModel().getMode();
		selectedModeBeforeResult = resource.getPlayerConfig().getMode();
		Mode resultInputMode = compatibleResultInputMode(inputModeBeforeResult);
		resultInputModeChanged = resultInputMode != inputModeBeforeResult;
		resultInputModeRestored = false;
		if (resultInputModeChanged) {
			resource.getPlayerConfig().setMode(resultInputMode);
			main.getInputProcessor().setPlayConfig(
					resource.getPlayerConfig().getPlayConfig(resultInputMode)
			);
		}

		property = ResultKeyProperty.get(resource.getBMSModel().getMode());
		if (property == null) {
			property = ResultKeyProperty.BEAT_7K;
		}

		scoreSaveFailed = false;
		updateScoreDatabase();
		final boolean nonstopMix = bms.player.beatoraja.nonstop.MixRuntime.isMix(resource.getBMSModel());
		if (nonstopMix) {
			bms.player.beatoraja.nonstop.MixPlayRecorder.record(main, resource);
		}
		if (!nonstopMix && !bms.player.beatoraja.pattern.BMSIRSevenToNineModifier.isApplied(resource.getBMSModel())) {
			BMSIROrajaHelperBridge.publishResult(
				resource.getSongdata(),
				resource.getReplayData(),
				resource.getBMSModel().getMode(),
				resource.getScoreData()
			);
		}
		// リプレイの自動保存
		if (!scoreSaveFailed && resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY && !resource.isFreqOn() && !nonstopMix) {
			for (int i = 0; i < REPLAY_SIZE; i++) {
				if (ReplayAutoSaveConstraint.get(resource.getPlayerConfig().getAutoSaveReplay()[i]).isQualified(oldscore,
						resource.getScoreData())) {
					saveReplayData(i);
				}
			}
		}
		// コースモードの場合はリプレイデータをストックする
		if (resource.getCourseBMSModels() != null) {
			resource.addCourseReplay(resource.getReplayData());
			resource.addCourseGauge(resource.getGauge());
		}
		
		gaugeType = resource.getGrooveGauge().getType();

		loadSkin(SkinType.RESULT);
	}
	
	/** Longer than the server's pending-score replay delay (3 s). */
	static final long POST_SUBMIT_REFETCH_DELAY_MS = 4500;

	public void prepare() {
		state = STATE_OFFLINE;
		final ScoreData newscore = getNewScore();
		BMSIRArenaClient.onMusicResultPrepared(
				newscore,
				newscore != null && newscore.getClear() == Failed.id
		);

		ranking = resource.getRankingData() != null && resource.getCourseBMSModels() == null ? resource.getRankingData() : new RankingData();
		rankingOffset = 0;
		if (resource.getSongdata() != null && ranking.hasCachedScores()) ranking.restoreCachedScores(ranking.getScoresSnapshot());
		// TODO スコアハッシュがあり、有効期限が切れていないものを送信する？
		final IRStatus[] ir = main.getIRStatus();
		final BMSIRManiacPlayContext maniacContext = resource.getManiacPlayContext();
		final FloatArray activeGauge = resource.getGauge()[resource.getGrooveGauge().getType()];
		// NANTOKA MANIA goes to the external ranking server on every saved play of an unmodified chart;
		// the server keeps each player's best.
		final boolean sendManiac = maniacContext != null
				&& resource.isUpdateScore()
				&& (bms.player.beatoraja.arena.bmsir.BMSIRNantokaIr.accepts(main, maniacContext.settings())
						? !bms.player.beatoraja.BMSIRLongNoteMode.isApplied(resource.getBMSModel())
						: BMSIRManiacApiClient.canSubmit(maniacContext.settings())
								&& BMSIRManiacApiClient.shouldSubmit(
										main,
										newscore,
										oldscore,
										activeGauge.get(activeGauge.size - 1) > 0.0
								));
		if ((ir.length > 0 || sendManiac)
				&& resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY
				&& !resource.isFreqOn()) {
			state = STATE_IR_PROCESSING;
			List<IRSendStatus> currentScores = new ArrayList<>();
        	for(IRStatus irc : ir) {
    			boolean send = resource.isUpdateScore() && !resource.isForceNoIRSend();
    			switch(irc.config.getIrsend()) {
    			case IRConfig.IR_SEND_ALWAYS:
    				break;
    			case IRConfig.IR_SEND_COMPLETE_SONG:
    				FloatArray gauge = resource.getGauge()[resource.getGrooveGauge().getType()];
    				send &= gauge.get(gauge.size - 1) > 0.0;
    				break;
    			case IRConfig.IR_SEND_UPDATE_SCORE:
    				send &= (newscore.getExscore() > oldscore.getExscore() || newscore.getClear() > oldscore.getClear()
    						|| newscore.getCombo() > oldscore.getCombo() || newscore.getMinbp() < oldscore.getMinbp());
    				break;
    			}
    			
			if(send) {
					IRSendStatus queued = new IRSendStatus(main, irc, resource.getSongdata(), newscore);
					main.irSendStatus.add(queued);
					currentScores.add(queued);
    			}
        	}
			
			// The queued retry runs after the result screen can be reused for another chart.
			final SongData submittedSong = resource.getSongdata();
			final String submittedHash = submittedSong == null ? null : submittedSong.getSha256();
			final var submittedModel = resource.getBMSModel();
			final int submittedLn = submittedModel.getLntype();
			final boolean forced = bms.player.beatoraja.BMSIRLongNoteMode.isApplied(submittedModel);
			final boolean separate = bms.player.beatoraja.BMSIRLongNoteMode.separatesScore(submittedModel);
			final int rivalLn = resource.getPlayerConfig().getLnmode();
			final RankingData submittedRanking = ranking;
			final ScoreData previous = oldscore;
			final String playerPath = main.getPlayerPath();
			final String playerId = main.getPlayerConfig().getId();
			Thread irprocess = new Thread(() -> {
				Runnable fetchRanking;
				boolean refetchAfterQueue = false;
				try {
					int irsend = 0;
					boolean succeed = true;
					List<IRSendStatus> removeIrSendStatus = new ArrayList<IRSendStatus>();
					for (IRSendStatus irc : currentScores) {
						try {
							if (irsend == 0) {
								timer.switchTimer(TIMER_IR_CONNECT_BEGIN, true);
							}
							irsend++;
							succeed &= irc.send();
							if (irc.retry < 0 || irc.retry > main.getConfig().getIrSendCount()) {
								removeIrSendStatus.add(irc);
							}
						} catch (Exception e) {
							logger.warn("IR送信時の例外: {}", e.getMessage());
							e.printStackTrace();
							// remove from queue
							removeIrSendStatus.add(irc);
						}
					}
					IRRankingContext refreshedContext = new IRRankingContext(submittedLn, forced);
					boolean rankingRefreshNeeded = currentScores.stream().anyMatch(score -> score.rankingRefreshRequested);
					main.irSendStatus.removeAll(removeIrSendStatus);
					if (sendManiac) {
						if (irsend == 0) timer.switchTimer(TIMER_IR_CONNECT_BEGIN, true);
						irsend++;
						submittedRanking.beginAccess();
						succeed &= BMSIRManiacApiClient.submitScore(
								main,
								maniacContext,
								newscore,
								submittedRanking
						);
					}

					fetchRanking = () -> {
						try {
							if (!canRefresh(submittedSong, submittedHash, playerId, main.getPlayerConfig().getId())) return;
							IRChartData request = IRChartData.forRanking(submittedSong, submittedLn, forced);
							IRResponse<bms.player.beatoraja.ir.IRScoreData[]> response = ir[0].connection.getPlayData(null, request);
							if (!canRefresh(submittedSong, submittedHash, playerId, main.getPlayerConfig().getId())) return;
							if(response.isSucceeded() && RankingData.matchesContract(response.getData(),
									request.bmsirRankingLnType, request.bmsirRankingNotes)) {
								submittedRanking.setContract(new IRLongNoteContract(request.bmsirRankingLnType, request.bmsirRankingNotes));
								if (!separate) {
									main.getRivalDataAccessor().updateAllRivalsScores(
											response.getData(),
											submittedSong,
											rivalLn
									);
								}
								submittedRanking.updateScore(response.getData(), newscore.getExscore() > previous.getExscore() ? newscore : previous);
									main.getRankingDataCache().updateSongAfterSuccessfulSubmit(
										submittedSong, refreshedContext, response.getData(),
										newscore.getExscore() > previous.getExscore() ? newscore : previous);
								for (IRSendStatus sent : currentScores) {
									if (!sent.rankingRefreshRequested || sent.status == null || sent.status != ir[0]) continue;
									main.getPersistentRankingDataStore().save(
											playerPath, playerId, sent.status,
											refreshedContext,
											RankingData.cacheIdentity(submittedSong,
												refreshedContext)
												+ ":" + request.bmsirRankingLnType + ":" + request.bmsirRankingNotes,
											response.getData());
								}
								if (ranking == submittedRanking && resource.getBMSModel() == submittedModel) {
									rankingOffset = submittedRanking.getRank() > 10 ? submittedRanking.getRank() - 5 : 0;
								}
								logger.info("IRからのスコア取得成功 : {}", response.getMessage());
							} else {
								logger.warn("IRからのスコア取得失敗 : {}", response.getMessage());
							}
						} catch (Exception e) {
							logger.warn("IRからのスコア取得時例外: {}", e.getMessage());
							e.printStackTrace();
						}
					};
					if(irsend > 0) {
						timer.switchTimer(succeed ? TIMER_IR_CONNECT_SUCCESS : TIMER_IR_CONNECT_FAIL, true);
						if (!sendManiac && rankingRefreshNeeded && ir[0].config.isImportrival()
								&& currentScores.stream().anyMatch(score -> score.status == ir[0])) {
							fetchRanking.run();
							refetchAfterQueue = newscore.getExscore() > previous.getExscore();
						}
					}
				} finally {
					state = STATE_IR_FINISHED;
					BMSIRArenaClient.onNormalResultReady();
				}
				// A busy server queues a new best and applies it a few seconds later; refresh once more then.
				if (refetchAfterQueue) {
					try {
						Thread.sleep(POST_SUBMIT_REFETCH_DELAY_MS);
					} catch (InterruptedException interrupted) {
						Thread.currentThread().interrupt();
						return;
					}
					fetchRanking.run();
				}
            });
			irprocess.start();
		}
		if (state == STATE_OFFLINE) {
			BMSIRArenaClient.onNormalResultReady();
		}

		final ScoreData cscore = resource.getCourseScoreData();
		play(newscore.getClear() != Failed.id && (cscore == null || cscore.getClear() != Failed.id) ? RESULT_CLEAR : RESULT_FAIL
				,resource.getConfig().getAudioConfig().isLoopResultSound());
	}

	public void shutdown() {
		restoreResultInputMode();
		stop(RESULT_CLEAR);
		stop(RESULT_FAIL);
		stop(RESULT_CLOSE);
	}

	private void startResultFadeout() {
		timer.switchTimer(TIMER_FADEOUT, true);
		if (getSound(RESULT_CLOSE) != null) {
			stop(RESULT_CLEAR);
			stop(RESULT_FAIL);
			play(RESULT_CLOSE);
		}
	}

	public void render() {
		long time = timer.getNowTime();
		timer.switchTimer(TIMER_RESULTGRAPH_BEGIN, true);
		timer.switchTimer(TIMER_RESULTGRAPH_END, true);

		if (((MusicResultSkin) getSkin()).getRankTime() == 0) {
			timer.switchTimer(TIMER_RESULT_UPDATESCORE, true);
		}
		if (time > getSkin().getInput()) {
			timer.switchTimer(TIMER_STARTINPUT, true);
		}
		if (!timer.isTimerOn(TIMER_FADEOUT)
				&& BMSIRArenaClient.consumeInterRoundResultExitDeadline()) {
			startResultFadeout();
		}

		if (timer.isTimerOn(TIMER_FADEOUT)) {
			if (timer.getNowTime(TIMER_FADEOUT) > getSkin().getFadeout()) {
				main.getAudioProcessor().stop((Note) null);

				final BMSPlayerInputProcessor input = main.getInputProcessor();
				main.getInputProcessor().resetAllKeyChangedTime();

				if (resource.getCourseBMSModels() != null) {
					if (resource.getGauge()[resource.getGrooveGauge().getType()]
							.get(resource.getGauge()[resource.getGrooveGauge().getType()].size - 1) <= 0) {
						if (resource.getCourseScoreData() != null) {
							// 未達曲のノーツをPOORとして加算
							final Array<FloatArray[]> coursegauge = resource.getCourseGauge();
							final int cg = resource.getCourseBMSModels().length;
							for (int i = 0; i < cg; i++) {
								if (coursegauge.size <= i) {
									resource.getCourseScoreData().setMinbp(resource.getCourseScoreData().getMinbp()
											+ resource.getCourseBMSModels()[i].getTotalNotes());
									resource.getCourseScoreData().setTotalDuration(resource.getCourseScoreData().getTotalDuration()
											+ 1000000L * resource.getCourseBMSModels()[i].getTotalNotes());
								}
							}
							// 不合格リザルト
							changeStateAfterRestoring(MainStateType.COURSERESULT);
						} else {
							// コーススコアがない場合は選曲画面へ
							changeStateAfterRestoring(MainStateType.MUSICSELECT);
						}
					} else if (resource.nextCourse()) {
						RankingData songrank = main.getRankingDataCache().get(resource.getSongdata(), main.getPlayerConfig().getLnmode());
						if(main.getIRStatus().length > 0 && songrank == null) {
							songrank = new RankingData();
							main.getRankingDataCache().put(resource.getSongdata(), main.getPlayerConfig().getLnmode(), songrank);
						}
						resource.setRankingData(songrank);

						changeStateAfterRestoring(MainStateType.PLAY);
					} else {
						// 合格リザルト
						changeStateAfterRestoring(MainStateType.COURSERESULT);
					}
				} else {
					resource.getPlayerConfig().setGauge(resource.getOrgGaugeOption());
					ResultKeyProperty.ResultKey key = null;
					for (int i = 0; i < property.getAssignLength(); i++) {
						if (property.getAssign(i) == ResultKeyProperty.ResultKey.REPLAY_DIFFERENT && input.getKeyState(i)) {
							key = ResultKeyProperty.ResultKey.REPLAY_DIFFERENT;
							break;
						}
						if (property.getAssign(i) == ResultKeyProperty.ResultKey.REPLAY_SAME && input.getKeyState(i)) {
							key = ResultKeyProperty.ResultKey.REPLAY_SAME;
							break;
						}
					}
					if (resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY
							&& key == ResultKeyProperty.ResultKey.REPLAY_DIFFERENT) {
						logger.info("オプションを変更せずリプレイ");
						// オプションを変更せず同じ譜面でリプレイ
						resource.getReplayData().randomoptionseed = -1;
						resource.reloadBMSFile();
						changeStateAfterRestoring(MainStateType.PLAY);
					} else if (resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY
							&& key == ResultKeyProperty.ResultKey.REPLAY_SAME) {
						// 同じ譜面でリプレイ
						if(resource.isUpdateScore()) {
							logger.info("同じ譜面でリプレイ");
						} else {
							logger.info("アシストモード時は同じ譜面でリプレイできません");
							resource.getReplayData().randomoptionseed = -1;
						}
						resource.reloadBMSFile();
						changeStateAfterRestoring(MainStateType.PLAY);
					} else {
						changeStateAfterRestoring(MainStateType.MUSICSELECT);
					}
				}
			}
		} else {
			if (time > getSkin().getScene()
					&& !BMSIRArenaClient.isAwaitingNormalResult()
					&& !BMSIRArenaClient.isAwaitingArenaResult()) {
				startResultFadeout();
			}
		}

	}

	public void input() {
		super.input();
		long time = timer.getNowTime();
		final BMSPlayerInputProcessor inputProcessor = main.getInputProcessor();

		if (!timer.isTimerOn(TIMER_FADEOUT) && timer.isTimerOn(TIMER_STARTINPUT)) {
			if (time > getSkin().getInput()) {
				boolean ok = false;
				for (int i = 0; i < property.getAssignLength(); i++) {
					if (property.getAssign(i) == ResultKeyProperty.ResultKey.CHANGE_GRAPH && inputProcessor.getKeyState(i) && inputProcessor.resetKeyChangedTime(i)) {
						if(gaugeType >= GrooveGauge.ASSISTEASY && gaugeType <= GrooveGauge.HAZARD) {
							gaugeType = (gaugeType + 1) % 6;
						} else {
							gaugeType = (gaugeType - 5) % 3 + 6;
						}
					} else if (property.getAssign(i) != null && inputProcessor.getKeyState(i) && inputProcessor.resetKeyChangedTime(i)) {
						ok = true;
					}
				}

				if (inputProcessor.isControlKeyPressed(ControlKeys.ESCAPE) || inputProcessor.isControlKeyPressed(ControlKeys.ENTER)) {
					ok = true;
				}

				if (resource.getScoreData() == null || ok) {
					if (((MusicResultSkin) getSkin()).getRankTime() != 0
							&& !timer.isTimerOn(TIMER_RESULT_UPDATESCORE)) {
						timer.switchTimer(TIMER_RESULT_UPDATESCORE, true);
					} else if (!BMSIRArenaClient.isAwaitingNormalResult()
							&& !BMSIRArenaClient.isAwaitingArenaResult()
							&& (state == STATE_OFFLINE || state == STATE_IR_FINISHED
							|| time - timer.getTimer(TIMER_IR_CONNECT_BEGIN) >= 1000)) {
						startResultFadeout();
					}
				}

				if(inputProcessor.isControlKeyPressed(ControlKeys.NUM1)) {
					saveReplayData(0);				
				} else if(inputProcessor.isControlKeyPressed(ControlKeys.NUM2)) {
					saveReplayData(1);				
				} else if(inputProcessor.isControlKeyPressed(ControlKeys.NUM3)) {
					saveReplayData(2);				
				} else if(inputProcessor.isControlKeyPressed(ControlKeys.NUM4)) {
					saveReplayData(3);				
				}

				if(inputProcessor.isActivated(KeyCommand.OPEN_IR)) {
					this.executeEvent(EventType.open_ir);
				}
			}
		}
	}

	static boolean canRefresh(SongData song, String hash, String player, String currentPlayer) {
		return song != null && hash != null && hash.equals(song.getSha256())
				&& java.util.Objects.equals(player, currentPlayer);
	}

	public void saveReplayData(int index) {
		if (resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY && resource.getCourseBMSModels() == null
				&& resource.getScoreData() != null) {
			if (saveReplay[index] != ReplayStatus.SAVED && resource.isUpdateScore()) {
				ReplayData rd = resource.getReplayData();
				finishReplaySave(index, main.getPlayDataAccessor().tryWriteReplayData(rd, resource.getBMSModel(),
						resource.getPlayerConfig().getLnmode(), index));
			}
		}
	}

	private void updateScoreDatabase() {
		ScoreData newscore = resource.getScoreData();
		if (newscore == null) {
			if (resource.getCourseScoreData() != null) {
				resource.getCourseScoreData()
						.setMinbp(resource.getCourseScoreData().getMinbp() + NantokaManiaRules.totalNotes(resource.getBMSModel()));
				resource.getCourseScoreData().setClear(Failed.id);
			}
			return;
		}
		final boolean persistScore = shouldPersistScore(
				resource.getBMSModel(), resource.getConfig().getWorkDirectory());
		if (!persistScore) {
			resource.setUpdateScore(false);
			resource.setUpdateCourseScore(false);
			resource.setForceNoIRSend(true);
		}
		final ScoreData oldsc = main.getPlayDataAccessor().readScoreData(resource.getBMSModel(),
				resource.getPlayerConfig().getLnmode());
		oldscore = oldsc != null ? oldsc : new ScoreData();

		getScoreDataProperty().setTargetScore(oldscore.getExscore(), resource.getTargetScoreData() != null ? resource.getTargetScoreData().getExscore() : 0, NantokaManiaRules.totalNotes(resource.getBMSModel()));
		getScoreDataProperty().update(newscore);
		// duration average
		int count = 0;
		avgduration = newscore.getAvgjudge();
		avg = newscore.getAvg();
		stddev = newscore.getStddev();
		timingDistribution.init();
		BMSModel model = resource.getBMSModel();
		final int lanes = model.getMode().key;
		for (TimeLine tl : model.getAllTimeLines()) {
			for (int i = 0; i < lanes; i++) {
				Note n = tl.getNote(i);
				if (n != null && !((model.getLnmode() == 1 || (model.getLnmode() == 0 && model.getLntype() == BMSModel.LNTYPE_LONGNOTE))
						&& n instanceof LongNote && ((LongNote) n).isEnd())) {
					int state = n.getState();
					int time = n.getPlayTime();
					if (state >= 1) {
						count++;
						timingDistribution.add(time);
					}
				}
			}
		}
		timingDistribution.statisticValueCalcuate();

		// Course per-song lamps also apply to a single song using MANIAC Dan gauge.
		resource.getScoreData().setClear(
				bms.player.beatoraja.play.CourseGaugePolicy.perSongClear(
						resource.getCourseBMSModels() != null
								|| resource.getReplayData().bmsirCourseGaugeInitialValue > 0,
						resource.getScoreData().getClear()));
		if (resource.getCourseBMSModels() != null && resource.getCourseData() != null) {
			int stageIndex = resource.getCourseIndex();
			SongData[] courseSongs = resource.getCourseData().getSong();
			if (stageIndex >= 0 && stageIndex < courseSongs.length && courseSongs[stageIndex] != null) {
				SongData courseSong = courseSongs[stageIndex];
				String chartHash = courseSong.getSha256() != null && !courseSong.getSha256().isBlank()
						? resource.getBMSModel().getSHA256()
						: resource.getBMSModel().getMD5();
				resource.setBmsirCourseStage(stageIndex, new IRCourseData.StageResult(
						chartHash,
						newscore.getNotes(),
						newscore.getExscore(),
						newscore.getMinbp(),
						newscore.getClear(),
						newscore.getClear(),
						resource.getAssist(),
						newscore.getEpg() + newscore.getLpg(),
						newscore.getEgr() + newscore.getLgr(),
						newscore.getEgd() + newscore.getLgd(),
						newscore.getEbd() + newscore.getLbd(),
						newscore.getEpr() + newscore.getLpr() + newscore.getEms() + newscore.getLms(),
						newscore.getCombo(),
						newscore.getOption(),
						newscore.getBmsirEffectiveLnType()));
			}
		}
		// コースモードの場合はコーススコアに加算・累積する
		if (resource.getCourseBMSModels() != null) {
			ScoreData cscore = resource.getCourseScoreData();
			if (cscore == null) {
				cscore = new ScoreData();
				cscore.setMinbp(0);
				int notes = 0;
				int courseLnType = 0;
				for (BMSModel mo : resource.getCourseBMSModels()) {
					notes += NantokaManiaRules.totalNotes(mo);
					courseLnType = Math.max(courseLnType, IRLongNoteContract.fromModel(mo, mo.getLntype(), false).lntype());
				}
				cscore.setNotes(notes);
				cscore.setBmsirEffectiveLnType(courseLnType);
				cscore.setDeviceType(newscore.getDeviceType());
				cscore.setOption(newscore.getOption());
				cscore.setJudgeAlgorithm(newscore.getJudgeAlgorithm());
				cscore.setRule(newscore.getRule());
				resource.setCourseScoreData(cscore);
			}
			cscore.setPassnotes(cscore.getPassnotes() + newscore.getPassnotes());
			if (newscore.isBmsirFloatingHispeedUsed()) cscore.setBmsirFloatingHispeedUsed(true);
			cscore.setBmsirEffectiveLnType(Math.max(cscore.getBmsirEffectiveLnType(), newscore.getBmsirEffectiveLnType()));
			cscore.setEpg(cscore.getEpg() + newscore.getEpg());
			cscore.setLpg(cscore.getLpg() + newscore.getLpg());
			cscore.setEgr(cscore.getEgr() + newscore.getEgr());
			cscore.setLgr(cscore.getLgr() + newscore.getLgr());
			cscore.setEgd(cscore.getEgd() + newscore.getEgd());
			cscore.setLgd(cscore.getLgd() + newscore.getLgd());
			cscore.setEbd(cscore.getEbd() + newscore.getEbd());
			cscore.setLbd(cscore.getLbd() + newscore.getLbd());
			cscore.setEpr(cscore.getEpr() + newscore.getEpr());
			cscore.setLpr(cscore.getLpr() + newscore.getLpr());
			cscore.setEms(cscore.getEms() + newscore.getEms());
			cscore.setLms(cscore.getLms() + newscore.getLms());
			cscore.setMinbp(cscore.getMinbp() + newscore.getMinbp());
			cscore.setTotalDuration(cscore.getTotalDuration() + newscore.getTotalDuration());
			if (resource.getGauge()[resource.getGrooveGauge().getType()].get(resource.getGauge()[resource.getGrooveGauge().getType()].size - 1) > 0) {
				if (resource.getAssist() > 0) {
					if(resource.getAssist() == 1 && cscore.getClear() != ClearType.AssistEasy.id) cscore.setClear(ClearType.LightAssistEasy.id);
					else cscore.setClear(ClearType.AssistEasy.id);
				} else if(!(cscore.getClear() == ClearType.LightAssistEasy.id || cscore.getClear() == ClearType.AssistEasy.id)) {
					if(resource.getCourseIndex() == resource.getCourseBMSModels().length - 1) {
						int courseTotalNotes = 0;
						for(int i = 0; i < resource.getCourseBMSModels().length; i++) {
							courseTotalNotes += resource.getCourseBMSModels()[i].getTotalNotes();
						}
						if (courseTotalNotes == resource.getMaxcombo()) {
							if (cscore.getJudgeCount(2) == 0) {
								if (cscore.getJudgeCount(1) == 0) {
									cscore.setClear(ClearType.Max.id);
								} else {
									cscore.setClear(ClearType.Perfect.id);
								}
							} else {
								cscore.setClear(ClearType.FullCombo.id);
							}
						} else {
							cscore.setClear(resource.getGrooveGauge().getClearType().id);
						}
					}
				}
			} else {
				cscore.setClear(Failed.id);

				boolean b = false;
				// 残りの曲がある場合はtotalnotesをBPに加算する
				for (BMSModel m : resource.getCourseBMSModels()) {
					if (b) {
						cscore.setMinbp(cscore.getMinbp() + m.getTotalNotes());
					}
					if (m == resource.getBMSModel()) {
						b = true;
					}
				}
			}
			newscore = cscore;
		}

		if (isFreqTrainerEnabled()) {
			resource.getScoreData().setClear(NoPlay.id);
		}

		if (persistScore && resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY
				&& !(isFreqTrainerEnabled() && isFreqNegative())) {
			if (!main.getPlayDataAccessor().tryWriteScoreData(resource.getScoreData(), resource.getBMSModel(),
					resource.getPlayerConfig().getLnmode(), resource.isUpdateScore())) {
				reportScoreSaveFailure();
			}
		} else if (!persistScore) {
			logger.info("試遊プレイのため、スコアとリプレイは保存されません");
		} else {
			logger.info("プレイモードが{}のため、スコア登録はされません", resource.getPlayMode().mode.name());
		}
	}

	public int getJudgeCount(int judge, boolean fast) {
		ScoreData score = resource.getScoreData();
		if (score != null) {
			switch (judge) {
			case 0:
				return fast ? score.getEpg() : score.getLpg();
			case 1:
				return fast ? score.getEgr() : score.getLgr();
			case 2:
				return fast ? score.getEgd() : score.getLgd();
			case 3:
				return fast ? score.getEbd() : score.getLbd();
			case 4:
				return fast ? score.getEpr() : score.getLpr();
			case 5:
				return fast ? score.getEms() : score.getLms();
			}
		}
		return 0;
	}

	@Override
	public void dispose() {
		super.dispose();
	}

	public int getTotalNotes() {
		return NantokaManiaRules.totalNotes(resource.getBMSModel());
	}

	public ScoreData getNewScore() {
		return resource.getScoreData();
	}

	static Mode compatibleResultInputMode(Mode mode) {
		return switch (mode) {
			case BEAT_5K -> Mode.BEAT_7K;
			case BEAT_10K -> Mode.BEAT_14K;
			default -> mode;
		};
	}

	private void changeStateAfterRestoring(MainStateType state) {
		restoreResultInputMode();
		main.changeState(state);
	}

	private void restoreResultInputMode() {
		if (!resultInputModeChanged || resultInputModeRestored) {
			return;
		}
		resource.getPlayerConfig().setMode(selectedModeBeforeResult);
		main.getInputProcessor().setPlayConfig(
				resource.getPlayerConfig().getPlayConfig(inputModeBeforeResult)
		);
		main.getInputProcessor().resetAllKeyState();
		resultInputModeRestored = true;
	}
}
