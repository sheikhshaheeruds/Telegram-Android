package org.telegram.messenger.voip.recording;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AudioRecordingTimelineTest {

    private static final long MS = 1_000_000L;

    private final AudioRecordingTimeline timeline = new AudioRecordingTimeline(48000, 100 * MS);

    @Test
    public void continuousAudioNeedsNoCorrection() {
        assertEquals(0, timeline.align(0, 480));
        assertEquals(0, timeline.align(10 * MS, 480));
        assertEquals(960, timeline.writtenSamples());
    }

    @Test
    public void jitterWithinToleranceIsIgnored() {
        timeline.align(0, 480);
        assertEquals(0, timeline.align(90 * MS, 480));
        assertEquals(0, timeline.align(5 * MS, 480));
        assertEquals(1440, timeline.writtenSamples());
    }

    @Test
    public void gapIsFilledWithSilence() {
        timeline.align(0, 480);
        assertEquals(48000 - 480, timeline.align(1000 * MS, 480));
        assertEquals(48480, timeline.writtenSamples());
    }

    @Test
    public void lateFirstBlockIsPrecededBySilence() {
        assertEquals(24000, timeline.align(500 * MS, 480));
    }

    @Test
    public void audioAheadOfClockIsDropped() {
        timeline.align(0, 48000);
        assertEquals(-480, timeline.align(500 * MS, 480));
        assertEquals(48000, timeline.writtenSamples());
    }

    @Test
    public void partiallyOverlappingBlockLosesOnlyItsStart() {
        timeline.align(0, 48000);
        assertEquals(-9600, timeline.align(800 * MS, 24000));
        assertEquals(48000 + 14400, timeline.writtenSamples());
    }

    @Test
    public void endIsPaddedToTheRequestedTime() {
        timeline.align(0, 480);
        assertEquals(96000 - 480, timeline.padTo(2000 * MS));
        assertEquals(96000, timeline.writtenSamples());
        assertEquals(0, timeline.padTo(1000 * MS));
    }

    @Test
    public void longRecordingDoesNotOverflow() {
        final long tenHoursNs = 36_000_000L * MS;
        assertEquals(36_000L * 48000, timeline.align(tenHoursNs, 480));
    }
}
