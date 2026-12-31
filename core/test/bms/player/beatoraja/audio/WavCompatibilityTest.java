package bms.player.beatoraja.audio;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WavCompatibilityTest {
    private static byte[] wav(boolean extended, boolean padded, int type) {
        ByteBuffer b = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(0).put("WAVEJUNK".getBytes()).putInt(1).put((byte) 7);
        if (padded) b.put((byte) 0);
        b.put("fmt ".getBytes()).putInt(extended ? 40 : 16);
        b.putShort((short) (extended ? 0xfffe : type)).putShort((short) 1);
        b.putInt(44100).putInt(176400).putShort((short) 4).putShort((short) 32);
        if (extended) {
            b.putShort((short) 22).putShort((short) 32).putInt(4);
            b.putInt(type).putInt(0x00100000).putLong(0x719b3800aa000080L);
        }
        b.put("data".getBytes()).putInt(8);
        if (type == 1) b.putInt(-1073741824).putInt(536870912);
        else b.putFloat(-0.5f).putFloat(0.25f);
        b.put("LIST".getBytes()).putInt(0);
        b.putInt(4, b.position() - 8);
        return java.util.Arrays.copyOf(b.array(), b.position());
    }

    @Test
    void readsPaddedAndUnpaddedChunksWithoutMixingInTrailingMetadata() throws Exception {
        PCM.PCMLoader loader = new PCM.PCMLoader(null, true, 1024);
        for (boolean extended : new boolean[]{true, false}) {
            for (boolean padded : new boolean[]{true, false}) {
                for (int type : new int[]{1, 3}) {
                    loader.loadPCM(new ByteArrayInputStream(wav(extended, padded, type)), "sample.WAV");
                    assertArrayEquals(new float[]{-0.5f, 0.25f}, FloatPCM.loadPCM(loader).sample);
                }
            }
        }
    }

    @Test
    void rejectsUnknownSubtype() {
        PCM.PCMLoader loader = new PCM.PCMLoader(null, true, 1024);
        assertThrows(IOException.class, () ->
                loader.loadPCM(new ByteArrayInputStream(wav(true, true, 7)), "invalid.wav"));
    }
}
