package bms.player.beatoraja.play;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BgmClockTest {
	@Test void playbackTracksFrameRateChangesAndPause() {
		BgmClock clock = new BgmClock();
		for (int speed : new int[]{25, 50, 100, 200, 300, 0}) {
			clock.update(500_000, 12_000, speed);
			assertEquals(500_000, clock.position(11_999));
			assertEquals(500_000 + 10 * speed, clock.position(13_000));
			assertEquals(speed == 0 ? 10_000_000 : 30_000_000 / speed, clock.waitNanos(300));
			assertEquals(10_000_000, clock.waitNanos(60_000_000));
		}
	}
}
