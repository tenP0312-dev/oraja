package bms.player.beatoraja.skin;

import com.badlogic.gdx.math.Rectangle;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SkinOffsetCenterTest {
	@Test void sizeAnchorsRespectLegacyAndRelativeTranslation() {
		var off = new SkinObject.SkinOffset();
		off.x = 4;
		off.y = 8;
		off.w = 10;
		off.h = 20;
		for (boolean relative : new boolean[]{false, true}) {
			for (int anchor = 0; anchor <= 9; anchor++) {
				var area = new Rectangle(0, 0, 1, 1);
				SkinObject.applyOffset(area, off, anchor, relative);
				int x = anchor == 0 ? (relative ? 0 : 5) : (anchor - 1) % 3 * 5;
				int y = anchor == 0 ? (relative ? 0 : 10) : (anchor - 1) / 3 * 10;
				assertEquals(new Rectangle((relative ? 0 : 4) - x, (relative ? 0 : 8) - y, 11, 21), area);
			}
		}
	}
}
