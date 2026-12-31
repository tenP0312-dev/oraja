package bms.player.beatoraja.result;

import static bms.player.beatoraja.ClearType.*;
import static bms.player.beatoraja.skin.SkinProperty.*;
import static bms.player.beatoraja.SystemSoundManager.SoundType.*;

import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import bms.player.beatoraja.input.KeyCommand;
import com.badlogic.gdx.utils.FloatArray;

import bms.model.BMSModel;
import bms.player.beatoraja.*;
import bms.player.beatoraja.MainController.IRStatus;
import bms.player.beatoraja.input.BMSPlayerInputProcessor;
import bms.player.beatoraja.input.KeyBoardInputProcesseor.ControlKeys;
import bms.player.beatoraja.bmsir.BMSIRTestPlayFolder;
import bms.player.beatoraja.ir.*;
import bms.player.beatoraja.skin.SkinType;
import bms.player.beatoraja.skin.property.EventFactory.EventType;

/**
 * コースリザルト
 *
 * @author exch
 */
public class CourseResult extends AbstractResult {
	private static final Logger logger = LoggerFactory.getLogger(CourseResult.class);

	static boolean canWriteScore(boolean persistScore, BMSPlayerMode mode) {
		return persistScore && mode.mode == BMSPlayerMode.Mode.PLAY;
	}

	static boolean shouldPersistScore(BMSModel[] models, String workDirectory) {
		return !BMSIRTestPlayFolder.containsAny(models, workDirectory);
	}

	private final List<IRSendStatus> irSendStatus = new java.util.concurrent.CopyOnWriteArrayList<>();

	private ResultKeyProperty property;
	private BMSIRCourseQualification.Result bmsirQualification =
			new BMSIRCourseQualification.Result(BMSIRCourseQualification.Status.NONE, "");

	public CourseResult(MainController main) {
		super(main);
	}

	/** Constructor for an isolated Skin Select preview. */
	protected CourseResult(MainController main, PlayerResource resource) {
		super(main, resource);
	}

	public void create() {
		for(int i = 0;i < REPLAY_SIZE;i++) {
			saveReplay[i] = main.getPlayDataAccessor().existsReplayData(resource.getCourseBMSModels(),
					resource.getPlayerConfig().getLnmode(), i ,resource.getConstraint()) ? ReplayStatus.EXIST : ReplayStatus.NOT_EXIST ;
		}

		for(int i = resource.getCourseGauge().size;i < resource.getCourseBMSModels().length;i++) {
			FloatArray[] list = new FloatArray[resource.getGrooveGauge().getGaugeTypeLength()];
			for(int type = 0; type < list.length; type++) {
				list[type] = new FloatArray();
				for(int l = 0;l < (resource.getCourseBMSModels()[i].getLastNoteTime() + 500) / 500;l++) {
					list[type].add(0f);
				}
			}
			resource.getCourseGauge().add(list);
		}

		property = ResultKeyProperty.get(resource.getBMSModel().getMode());
		if(property == null) {
			property = ResultKeyProperty.BEAT_7K;
		}

		scoreSaveFailed = false;
		updateScoreDatabase();
		if (resource.getCourseData() != null) {
			bmsirQualification = BMSIRCourseQualification.evaluate(
					resource.getCourseData().getBmsirQualification(),
					resource.getCourseData(),
					resource.getCourseScoreData(),
					resource.getBmsirCourseStages());
		}

		// リプレイの自動保存
		if(!scoreSaveFailed && resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY){
			for(int i=0;i<REPLAY_SIZE;i++){
				if(MusicResult.ReplayAutoSaveConstraint.get(resource.getPlayerConfig().getAutoSaveReplay()[i]).isQualified(oldscore ,getNewScore())) {
					saveReplayData(i);
				}
			}
		}

		gaugeType = resource.getGrooveGauge().getType();

		loadSkin(SkinType.COURSE_RESULT);
	}
	
	public void prepare() {
		state = STATE_OFFLINE;
		final PlayerConfig config = resource.getPlayerConfig();
		final ScoreData newscore = getNewScore();

		ranking = resource.getRankingData() != null && resource.getCourseBMSModels() != null ? resource.getRankingData() : new RankingData();
		if (resource.getCourseData() != null && ranking.hasCachedScores()) ranking.restoreCachedScores(ranking.getScoresSnapshot());
		rankingOffset = 0;
		final IRStatus[] ir = main.getIRStatus();
		if (ir.length > 0 && resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY) {
			state = STATE_IR_PROCESSING;
			
			boolean uln = false;
			for(BMSModel model : resource.getCourseBMSModels()) {
				if(model.containsUndefinedLongNote()) {
					uln = true;
					break;
				}
			}
			final int lnmode = newscore.getBmsirEffectiveLnType() >= 0
					? newscore.getBmsirEffectiveLnType() : uln ? config.getLnmode() : 0;
			
        	for(IRStatus irc : ir) {
    			boolean send = resource.isUpdateCourseScore() && !resource.isForceNoIRSend() && resource.getCourseData().isRelease();
    			switch(irc.config.getIrsend()) {
    			case IRConfig.IR_SEND_ALWAYS:
    				break;
    			case IRConfig.IR_SEND_COMPLETE_SONG:
//    				FloatArray gauge = resource.getGauge()[resource.getGrooveGauge().getType()];
//    				send &= gauge.get(gauge.size - 1) > 0.0;
    				break;
    			case IRConfig.IR_SEND_UPDATE_SCORE:
//    				send &= (newscore.getExscore() > oldscore.getExscore() || newscore.getClear() > oldscore.getClear()
//    						|| newscore.getCombo() > oldscore.getCombo() || newscore.getMinbp() < oldscore.getMinbp());
    				break;
    			}
    			
    			if(send) {
					irSendStatus.add(new IRSendStatus(this, irc, resource.getCourseData(), lnmode, newscore));
    			}
        	}

			Thread irprocess = new Thread(() -> {
				try {
					int irsend = 0;
					boolean succeed = true;
					List<IRSendStatus> removeIrSendStatus = new ArrayList<>();

					for (IRSendStatus irc : irSendStatus) {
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
							logger.warn("IR送信時の例外:{}", e.getMessage());
							e.printStackTrace();
							// remove from queue
							removeIrSendStatus.add(irc);
						}
					}
					boolean rankingRefreshNeeded = irSendStatus.stream().anyMatch(score -> score.rankingRefreshRequested);
					irSendStatus.removeAll(removeIrSendStatus);

					if (irsend > 0 && rankingRefreshNeeded && ir[0].config.isImportrival()
							&& irSendStatus.stream().anyMatch(score -> score.status == ir[0])) {
						timer.switchTimer(succeed ? TIMER_IR_CONNECT_SUCCESS : TIMER_IR_CONNECT_FAIL, true);
						try {
							IRCourseData request = IRCourseData.forRanking(resource.getCourseData(), lnmode,
									bms.player.beatoraja.BMSIRLongNoteMode.isApplied(resource.getBMSModel()));
							IRResponse<bms.player.beatoraja.ir.IRScoreData[]> response = ir[0].connection.getCoursePlayData(null, request);
							if (response.isSucceeded() && RankingData.matchesContract(response.getData(),
									request.bmsirRankingLnType, request.bmsirRankingNotes)) {
								ranking.setContract(new IRLongNoteContract(request.bmsirRankingLnType, request.bmsirRankingNotes));
								ranking.updateScore(response.getData(), newscore.getExscore() > oldscore.getExscore() ? newscore : oldscore);
								main.getRankingDataCache().updateCourseAfterSuccessfulSubmit(
										resource.getCourseData(),
										new IRRankingContext(lnmode, bms.player.beatoraja.BMSIRLongNoteMode.isApplied(resource.getBMSModel())),
										response.getData(), newscore.getExscore() > oldscore.getExscore() ? newscore : oldscore);
								for (IRSendStatus sent : irSendStatus) {
									if (!sent.rankingRefreshRequested || sent.status == null || sent.status != ir[0]) continue;
									main.getPersistentRankingDataStore().save(
											main.getPlayerPath(), main.getPlayerConfig().getId(), sent.status,
											new IRRankingContext(lnmode, bms.player.beatoraja.BMSIRLongNoteMode.isApplied(resource.getBMSModel())),
											RankingData.cacheIdentity(resource.getCourseData(),
													new IRRankingContext(lnmode, bms.player.beatoraja.BMSIRLongNoteMode.isApplied(resource.getBMSModel())))
												+ ":" + request.bmsirRankingLnType + ":" + request.bmsirRankingNotes,
										response.getData());
								}
								rankingOffset = ranking.getRank() > 10 ? ranking.getRank() - 5 : 0;
								logger.info("IRからのスコア取得成功 : {}", response.getMessage());
							} else {
								logger.warn("IRからのスコア取得失敗 : {}", response.getMessage());
							}
						} catch (Exception e) {
							logger.warn("IRからのスコア取得時例外:{}", e.getMessage());
							e.printStackTrace();
						}
					}
				} finally {
					state = STATE_IR_FINISHED;
				}
			});
			irprocess.start();
		}

		submitNantokaCourse(newscore);

		boolean qualifiedClear = newscore != null && newscore.getClear() != Failed.id
				&& (!bmsirQualification.hasRules() || bmsirQualification.passed());
		play(qualifiedClear ? (getSound(COURSE_CLEAR) != null ? COURSE_CLEAR : RESULT_CLEAR)
				: (getSound(COURSE_FAIL) != null ? COURSE_FAIL : RESULT_FAIL), resource.getConfig().getAudioConfig().isLoopCourseResultSound());
	}

	/** NANTOKA MANIA Dan: pass/fail is recorded only on the external ranking server, never in local course records. */
	private void submitNantokaCourse(ScoreData newscore) {
		final bms.player.beatoraja.arena.bmsir.BMSIRManiacPlayContext maniac = resource.getManiacPlayContext();
		final BMSModel[] models = resource.getCourseBMSModels();
		if (newscore == null || maniac == null || models == null || resource.getCourseData() == null
				|| resource.getPlayMode().mode != BMSPlayerMode.Mode.PLAY
				|| !bms.player.beatoraja.arena.bmsir.BMSIRNantokaIr.accepts(main, maniac.settings())
				|| !shouldPersistScore(models, resource.getConfig().getWorkDirectory())
				|| Arrays.stream(models).anyMatch(bms.player.beatoraja.BMSIRLongNoteMode::isApplied)) {
			return;
		}
		final int lnmode = Arrays.stream(models).anyMatch(BMSModel::containsUndefinedLongNote)
				? resource.getPlayerConfig().getLnmode() : 0;
		final RankingData target = ranking;
		Thread worker = new Thread(() -> {
			try {
				var scores = bms.player.beatoraja.arena.bmsir.BMSIRNantokaIr.submitCourse(main,
						resource.getCourseData(), models, resource.getConstraint(), maniac.settings(), lnmode, newscore);
				target.updateScore(scores, newscore);
				rankingOffset = target.getRank() > 10 ? target.getRank() - 5 : 0;
			} catch (Exception e) {
				logger.warn("NANTOKA IR course submission failed: {}", e.getMessage());
			}
		}, "bmsir-nantoka-course");
		worker.setDaemon(true);
		worker.start();
	}

	public void shutdown() {
		stop(getSound(COURSE_CLEAR) != null ? COURSE_CLEAR : RESULT_CLEAR);
		stop(getSound(COURSE_FAIL) != null ? COURSE_FAIL : RESULT_FAIL);
		stop(getSound(COURSE_CLOSE) != null ? COURSE_CLOSE : RESULT_CLOSE);
	}

	public void render() {
		long time = timer.getNowTime();
		timer.switchTimer(TIMER_RESULTGRAPH_BEGIN, true);
		timer.switchTimer(TIMER_RESULTGRAPH_END, true);
		timer.switchTimer(TIMER_RESULT_UPDATESCORE, true);

		if(time > getSkin().getInput()){
			timer.switchTimer(TIMER_STARTINPUT, true);
		}

		if (timer.isTimerOn(TIMER_FADEOUT)) {
			if (timer.getNowTime(TIMER_FADEOUT) > getSkin().getFadeout()) {
				resource.getPlayerConfig().setGauge(resource.getOrgGaugeOption());
				main.changeState(MainStateType.MUSICSELECT);
			}
		} else if (time > getSkin().getScene()) {
			timer.switchTimer(TIMER_FADEOUT, true);
			if(getSound(COURSE_CLOSE) != null || getSound(RESULT_CLOSE) != null) {
				stop(getSound(COURSE_CLEAR) != null ? COURSE_CLEAR : RESULT_CLEAR);
				stop(getSound(COURSE_FAIL) != null ? COURSE_FAIL : RESULT_FAIL);
				play(getSound(COURSE_CLOSE) != null ? COURSE_CLOSE : RESULT_CLOSE);
			}
		}

	}

	public void input() {
		super.input();
		final BMSPlayerInputProcessor inputProcessor = main.getInputProcessor();

		if (!timer.isTimerOn(TIMER_FADEOUT) && timer.isTimerOn(TIMER_STARTINPUT)) {
			boolean ok = false;
			for (int i = 0; i < property.getAssignLength(); i++) {
				if (property.getAssign(i) == ResultKeyProperty.ResultKey.CHANGE_GRAPH && inputProcessor.getKeyState(i) && inputProcessor.resetKeyChangedTime(i)) {
					gaugeType = (gaugeType - 5) % 3 + 6;
				} else if (property.getAssign(i) != null && inputProcessor.getKeyState(i) && inputProcessor.resetKeyChangedTime(i)) {
					ok = true;
				}
			}

			if (inputProcessor.isControlKeyPressed(ControlKeys.ESCAPE) || inputProcessor.isControlKeyPressed(ControlKeys.ENTER)) {
				ok = true;
			} 

			if (resource.getScoreData() == null || ok) {
				if (((CourseResultSkin) getSkin()).getRankTime() != 0 && !timer.isTimerOn(TIMER_RESULT_UPDATESCORE)) {
					timer.switchTimer(TIMER_RESULT_UPDATESCORE, true);
				} else if (state == STATE_OFFLINE || state == STATE_IR_FINISHED){
					timer.switchTimer(TIMER_FADEOUT, true);
					if(getSound(COURSE_CLOSE) != null || getSound(RESULT_CLOSE) != null) {
						stop(getSound(COURSE_CLEAR) != null ? COURSE_CLEAR : RESULT_CLEAR);
						stop(getSound(COURSE_FAIL) != null ? COURSE_FAIL : RESULT_FAIL);
						play(getSound(COURSE_CLOSE) != null ? COURSE_CLOSE : RESULT_CLOSE);
					}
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

	public void updateScoreDatabase() {
		final PlayerConfig config = resource.getPlayerConfig();
		BMSModel[] models = resource.getCourseBMSModels();
		final boolean persistScore = shouldPersistScore(
				models, resource.getConfig().getWorkDirectory());
		if (!persistScore) {
			resource.setUpdateCourseScore(false);
			resource.setForceNoIRSend(true);
		}
		final ScoreData newscore = getNewScore();
		if (newscore == null) {
			return;
		}
		boolean dp = false;
		for (BMSModel model : models) {
			dp |= model.getMode().player == 2;
		}
		newscore.setCombo(resource.getMaxcombo());
		newscore.setAvgjudge(newscore.getTotalDuration() / newscore.getNotes());
		int random = 0;
		if (config.getRandom() > 0
				|| (dp && (config.getRandom2() > 0 || config.getDoubleoption() > 0))) {
			random = 2;
		}
		if (config.getRandom() == 1
				&& (!dp || (config.getRandom2() == 1 && config.getDoubleoption() == 1))) {
			random = 1;
		}
		final ScoreData score = main.getPlayDataAccessor().readScoreData(models,
				config.getLnmode(), random, resource.getConstraint());
		oldscore = score != null ? score : new ScoreData();

		getScoreDataProperty().setTargetScore(oldscore.getExscore(), resource.getTargetScoreData() != null ? resource.getTargetScoreData().getExscore() : 0,
				Arrays.asList(resource.getCourseData().getSong()).stream().mapToInt(sd -> sd.getNotes()).sum());
		getScoreDataProperty().update(newscore);

		if (canWriteScore(persistScore, resource.getPlayMode())) {
			if (!main.getPlayDataAccessor().tryWriteScoreData(newscore, models, config.getLnmode(),
					random, resource.getConstraint(), resource.isUpdateCourseScore())) {
				reportScoreSaveFailure();
			}
		} else if (!persistScore) {
			logger.info("作業フォルダの譜面を含むため、コーススコアとリプレイは保存されません");
		}
	}

	public int getJudgeCount(int judge, boolean fast) {
		ScoreData score = resource.getCourseScoreData();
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

	public void saveReplayData(int index) {
		if (resource.getPlayMode().mode == BMSPlayerMode.Mode.PLAY && resource.getCourseScoreData() != null) {
			if (saveReplay[index] != ReplayStatus.SAVED && resource.isUpdateCourseScore()) {
				// 保存されているリプレイデータがない場合は、EASY以上で自動保存
				ReplayData[] rd = resource.getCourseReplay();
				for(int i = 0; i < rd.length; i++) {
					rd[i].gauge = resource.getPlayerConfig().getGauge();
				}
				finishReplaySave(index, main.getPlayDataAccessor().tryWriteReplayData(rd, resource.getCourseBMSModels(),
						resource.getPlayerConfig().getLnmode(), index, resource.getConstraint()));
			}
		}
	}

	public ScoreData getNewScore() {
		return resource.getCourseScoreData();
	}

	public BMSIRCourseQualification.Result getBmsirQualification() {
		return bmsirQualification;
	}

	static class IRSendStatus {
		public final IRConnection ir;
		public final IRStatus status;
		public final CourseData course;
		public final int lnmode;
		public final ScoreData score;
		public int retry = 0;
		public boolean rankingRefreshRequested = false;
		private final CourseResult owner;
		private final IRCourseData courseSnapshot;
		private final bms.player.beatoraja.ir.IRScoreData scoreSnapshot;
		
		public IRSendStatus(IRConnection ir, CourseData course, int lnmode, ScoreData score) {
			this.owner = null;
			this.ir = ir;
			this.status = null;
			this.course = course;
			this.lnmode = lnmode;
			this.score = score;
			this.courseSnapshot = new IRCourseData(course, lnmode);
			this.scoreSnapshot = new bms.player.beatoraja.ir.IRScoreData(score);
		}


		public IRSendStatus(CourseResult owner, IRStatus status, CourseData course, int lnmode, ScoreData score) {
			this.owner = owner;
			this.ir = status.connection;
			this.status = status;
			this.course = course;
			this.lnmode = lnmode;
			this.score = score;
			this.courseSnapshot = IRCourseData.forPlaySnapshot(course, lnmode,
					bms.player.beatoraja.BMSIRLongNoteMode.isApplied(owner.resource.getBMSModel()),
					owner.resource.getBmsirCourseStages(), owner.resource.getCourseBMSModels());
			this.scoreSnapshot = new bms.player.beatoraja.ir.IRScoreData(score);
		}
		
        public boolean send() {
			logger.info("IRへスコア送信中 : {}", course.getName());
            IRResponse<Object> send1 = ir.sendCoursePlayData(
                    courseSnapshot, scoreSnapshot);
            if(send1.isSucceeded()) {
				logger.info("IRスコア送信完了 : {}", course.getName());
                retry = -255;
                if (status != null) {
					if (owner != null) {
						IRRankingContext context = IRRankingContext.from(owner.main.getPlayerConfig());
						owner.main.getRankingDataCache().reloadCourseAfterSuccessfulSubmit(course, context);
					}
					rankingRefreshRequested = true;
                }
                return true;
            } else {
				logger.warn("IRスコア送信失敗 : {}", send1.getMessage());
                retry++;
                return false;
            }

		}
	}
}
