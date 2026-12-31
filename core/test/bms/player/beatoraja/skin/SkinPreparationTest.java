package bms.player.beatoraja.skin;

import bms.player.beatoraja.MainState;
import bms.player.beatoraja.skin.property.BooleanProperty;
import bms.player.beatoraja.skin.property.BooleanPropertyFactory;
import bms.player.beatoraja.skin.property.TimerProperty;
import bms.player.beatoraja.skin.property.TimerPropertyFactory;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SkinPreparationTest {
    private final MainState state = new MainState(null, null) {
        public void create() {}
        public void render() {}
    };
    private final SkinObject object = new SkinObject() {
        public void draw(Skin.SkinObjectRenderer renderer) {}
        public void dispose() {}
    };

    private void key(long time, int x, TimerProperty timer) {
        object.setDestination(time, x, 0, 10, 10, 0, 255, 255, 255, 255,
                0, 0, x, 0, 0, timer, new int[0]);
    }

    @Test void passiveConditionsAreSkippedOnlyWhileBuiltInTimerIsOff() {
        var calls = new AtomicInteger();
        key(0, 0, TimerPropertyFactory.getTimerProperty(1));
        state.timer.setTimerOff(1);
        var passive = new BooleanProperty() {
            public boolean isStatic(MainState s) { return false; }
            public boolean hasNoSideEffects() { return true; }
            public boolean get(MainState s) { calls.incrementAndGet(); return true; }
        };
        object.setDrawCondition(new BooleanProperty[]{passive});
        for (int i = 0; i < 100; i++) object.prepare(i, state);
        assertFalse(object.draw);
        assertEquals(0, calls.get());
        state.timer.setMicroTimer(1, 0);
        object.prepare(100, state);
        assertTrue(object.draw);
        assertEquals(1, calls.get());
        assertTrue(BooleanPropertyFactory.getBooleanProperty(-SkinProperty.OPTION_COURSE_STAGE1).hasNoSideEffects());
    }

    @Test void scriptedConditionCanTurnOnTimerAndScriptedTimerIsNotProbed() {
        key(0, 0, TimerPropertyFactory.getTimerProperty(1));
        state.timer.setTimerOff(1);
        object.setDrawCondition(new BooleanProperty[]{new BooleanProperty() {
            public boolean isStatic(MainState s) { return false; }
            public boolean get(MainState s) { s.timer.setMicroTimer(1, 0); return true; }
        }});
        object.prepare(0, state);
        assertTrue(object.draw);
        TimerProperty scripted = s -> { throw new AssertionError("unexpected probe"); };
        assertFalse(scripted.isDefinitelyOff(state));
    }

    @Test void keyframesHandleSeeksDuplicatesInterpolationAndLoop() {
        key(0, 0, null);
        key(20, 30, null);
        key(10, 10, null);
        key(10, 20, null);
        int[] times = {0, 5, 10, 11, 15, 20, 25, 10, 2};
        // Arena wraps the exact loop boundary back to time zero.
        int[] expected = {0, 5, 20, 21, 25, 0, 5, 20, 2};
        for (int i = 0; i < times.length; i++) {
            object.prepare(times[i], state);
            assertEquals(expected[i], object.region.x, 0.0001);
            assertEquals(expected[i], object.angle);
        }
    }

    @Test void longAnimationMatchesReverseScanForAllEasingModes() {
        for (int easing = 0; easing <= 3; easing++) {
            var item = new SkinObject() {
                public void draw(Skin.SkinObjectRenderer renderer) {}
                public void dispose() {}
            };
            for (int i = 0; i <= 128; i++) {
                item.setDestination(i * 7, i, 0, 10, 10, easing, 255, 255, 255, 255,
                        0, 0, 0, 0, -1, 0, new int[0]);
            }
            for (int n = 0; n <= 896; n++) {
                int time = (n * 113) % 897;
                int index = 128;
                while (index * 7 > time) index--;
                float rate = (time - index * 7) / 7f;
                float expected = index + switch (easing) {
                    case 1 -> rate * rate;
                    case 2 -> 1 - (rate - 1) * (rate - 1);
                    case 3 -> 0f;
                    default -> rate;
                };
                item.prepare(time, state);
                assertTrue(item.draw);
                assertEquals(expected, item.region.x, 0.0001);
            }
            item.prepare(897, state);
            assertFalse(item.draw);
        }
    }
}
