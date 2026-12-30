package org.telegram.messenger.voip.recording;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LetterboxTest {

    private static void assertBox(Letterbox box, int x, int y, int width, int height) {
        assertEquals(x, box.x);
        assertEquals(y, box.y);
        assertEquals(width, box.width);
        assertEquals(height, box.height);
    }

    @Test
    public void sameAspectFillsTheOutput() {
        assertBox(Letterbox.fit(640, 360, 1280, 720), 0, 0, 1280, 720);
    }

    @Test
    public void portraitInLandscapeIsCentered() {
        assertBox(Letterbox.fit(720, 1280, 1280, 720), 438, 0, 404, 720);
    }

    @Test
    public void landscapeInPortraitIsCentered() {
        assertBox(Letterbox.fit(1280, 720, 720, 1280), 0, 438, 720, 404);
    }

    @Test
    public void extremeAspectKeepsAVisiblePicture() {
        assertBox(Letterbox.fit(10000, 1, 720, 1280), 0, 639, 720, 2);
    }
}
