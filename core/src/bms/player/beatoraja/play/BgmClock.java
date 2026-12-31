package bms.player.beatoraja.play;

// Publish one consistent frame snapshot. Practice frequency is already in the chart.
final class BgmClock {
	private long chartUs;
	private long frameUs;
	private int percent;

	synchronized void update(long chartUs, long frameUs, int percent) {
		this.chartUs = chartUs;
		this.frameUs = frameUs;
		this.percent = percent;
	}

	synchronized long position(long nowUs) {
		return chartUs + Math.max(0, nowUs - frameUs) * percent / 100;
	}

	synchronized long waitNanos(long remainingUs) {
		// Recheck for speed changes even across long rests.
		return percent <= 0 ? 10_000_000L :
				Math.max(1, Math.min(10_000_000L, remainingUs * 100_000L / percent));
	}
}
