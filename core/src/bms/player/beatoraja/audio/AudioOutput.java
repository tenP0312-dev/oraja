package bms.player.beatoraja.audio;

final class AudioOutput {
	private AudioOutput() {}

	static float clip(float sample) {
		return Float.isFinite(sample) ? Math.max(-1f, Math.min(1f, sample)) : 0f;
	}

	static long retryDelayNanos(int frames, int sampleRate, long elapsedNanos) {
		return Math.max(0, frames * 1_000_000_000L / sampleRate - elapsedNanos);
	}
}
