package bms.player.beatoraja.play;

import static bms.player.beatoraja.skin.SkinProperty.TIMER_PLAY;

import java.util.concurrent.locks.LockSupport;
import com.badlogic.gdx.utils.Array;

import bms.model.BMSModel;
import bms.model.Note;
import bms.model.TimeLine;
import bms.player.beatoraja.Config;
import bms.player.beatoraja.audio.AudioDriver;


/**
 * キー音処理用クラス
 * 
 * @author exch
 */
public class KeySoundProcessor {

	private final BMSPlayer player;
	
	private final AudioDriver audio;
	/**
	 * BGレーン再生用スレッド
	 */
	private AutoplayThread autoThread;
	
	public KeySoundProcessor(BMSPlayer player) {
		this.player = player;
		audio = player.main.getAudioProcessor();
	}

	public void startBGPlay(BMSModel model, long starttime) {
		stopBGPlay();
		autoThread = new AutoplayThread(model, starttime);
		updateClock();
		autoThread.setDaemon(true);
		autoThread.start();
	}

	void updateClock() {
		if (autoThread != null) {
			autoThread.clock.update(player.timer.getNowMicroTime(TIMER_PLAY),
					player.timer.getStartMicroTime() + player.timer.getNowMicroTime(),
					player.timer.isFrozen() ? 0 : player.getPlaySpeed());
		}
	}
	
	public void stopBGPlay() {
		if (autoThread != null) {
			autoThread.stop = true;
			LockSupport.unpark(autoThread);
			autoThread = null;
		}
	}
	
	/**
	 * BGレーン再生用スレッド
	 *
	 * @author exch
	 */
	class AutoplayThread extends Thread {

		private volatile boolean stop;
		private final BgmClock clock = new BgmClock();

		private final long starttime;
		final TimeLine[] timelines;

		public AutoplayThread(BMSModel model, long starttime) {
			this.starttime = starttime;
			Array<TimeLine> tls = new Array<TimeLine>();
			for(TimeLine tl : model.getAllTimeLines()) {
				if(tl.getBackGroundNotes().length > 0) {
					tls.add(tl);
				}
			}
			timelines = tls.toArray(TimeLine.class);
		}

		@Override
		public void run() {
			final Config config = player.resource.getConfig();
			int p = 0;
			for (long time = starttime; p < timelines.length && timelines[p].getMicroTime() < time; p++)
				;

			while (!stop && p < timelines.length) {
				final long time = clock.position(System.nanoTime() / 1000);
				float volume = player.getAdjustedBackgroundVolume();
				if (volume < 0) {
					volume = config.getAudioConfig().getBgvolume();
				}
				// BGレーン再生
				while (p < timelines.length && timelines[p].getMicroTime() <= time) {
					for (Note n : timelines[p].getBackGroundNotes()) {
						if (stop) return;
						audio.play(n, volume, 0);
					}
					p++;
				}
				if (p < timelines.length) {
					LockSupport.parkNanos(clock.waitNanos(timelines[p].getMicroTime() - time));
				}
			}
		}
	}
}
