package bms.player.beatoraja.skin;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DigitBlendTest {
    private static class Batch extends SpriteBatch {
        int changes, draws, src, dst;
        @Override public void setBlendFunction(int source, int dest) {
            changes++;
            src = source;
            dst = dest;
        }
        @Override public void draw(Texture image, float x, float y, float w, float h) { draws++; }
        @Override public void setColor(Color color) {}
        @Override public Color getColor() { return Color.WHITE; }
    }

    @Test void sixDigitsUseOneBlendPairAndRestoreNormalForNextObject() throws Exception {
        // Allocate without a GL context, as in BgaDisplayToggleTest.
        var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) field.get(null);
        Batch batch = (Batch) unsafe.allocateInstance(Batch.class);
        var renderer = (Skin.SkinObjectRenderer) unsafe.allocateInstance(Skin.SkinObjectRenderer.class);
        var sprite = renderer.getClass().getDeclaredField("sprite");
        sprite.setAccessible(true);
        sprite.set(renderer, batch);
        var shaders = renderer.getClass().getDeclaredField("shaders");
        shaders.setAccessible(true);
        shaders.set(renderer, new ShaderProgram[6]);
        for (int mode : new int[]{2, 4, 9}) {
            batch.changes = batch.draws = 0;
            renderer.beginDigits();
            for (int i = 0; i < 6; i++) {
                renderer.setBlend(mode);
                renderer.draw((Texture) null, 0, 0, 1, 1);
            }
            assertEquals(6, batch.draws);
            assertEquals(1, batch.changes);
            renderer.endDigits();
            assertEquals(2, batch.changes);
            assertEquals(GL20.GL_SRC_ALPHA, batch.src);
            assertEquals(GL20.GL_ONE_MINUS_SRC_ALPHA, batch.dst);
            renderer.draw((Texture) null, 0, 0, 1, 1);
            assertEquals(4, batch.changes);
        }
    }
}
