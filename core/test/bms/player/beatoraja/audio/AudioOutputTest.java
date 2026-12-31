package bms.player.beatoraja.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AudioOutputTest {
	@Test void floatWavDoesNotWrap() throws Exception {
		float[] samples = {2f, -2f, .5f, -.5f, Float.NaN, Float.POSITIVE_INFINITY};
		var wav = new GdxSoundDriver.WavFileInputStream(new FloatPCM(2, 48000, 0, samples.length, samples));
		var data = ByteBuffer.wrap(wav.readNBytes(44 + samples.length * 2)).order(ByteOrder.LITTLE_ENDIAN);
		data.position(44);
		for (int expected : new int[]{32767, -32767, 16383, -16383, 0, 0}) {
			assertEquals(expected, data.getShort());
		}
	}

	@Test void failedWriteOnlyWaitsForUnspentBufferTime() {
		assertEquals(7_000_000L, AudioOutput.retryDelayNanos(480, 48000, 3_000_000));
		assertEquals(0, AudioOutput.retryDelayNanos(441, 44100, 50_000_000));
	}
}
