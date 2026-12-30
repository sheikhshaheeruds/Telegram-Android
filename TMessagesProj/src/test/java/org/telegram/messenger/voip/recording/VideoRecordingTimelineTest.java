package org.telegram.messenger.voip.recording;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VideoRecordingTimelineTest {

    private final VideoRecordingTimeline timeline = new VideoRecordingTimeline(1000);

    @Test
    public void timesAreRelativeToTheStart() {
        assertEquals(0, timeline.next(1000));
        assertEquals(5000, timeline.next(6000));
    }

    @Test
    public void frameFromBeforeTheStartIsRejected() {
        assertEquals(VideoRecordingTimeline.REJECTED, timeline.next(999));
    }

    @Test
    public void repeatedOrEarlierTimeIsRejected() {
        timeline.next(9000);
        assertEquals(VideoRecordingTimeline.REJECTED, timeline.next(9000));
        assertEquals(VideoRecordingTimeline.REJECTED, timeline.next(8000));
        assertEquals(1000_000, timeline.next(1001_000));
    }

    @Test
    public void timesInTheSameMicrosecondAreRejected() {
        assertEquals(5000, timeline.next(6000));
        assertEquals(VideoRecordingTimeline.REJECTED, timeline.next(6500));
        assertEquals(6000, timeline.next(7000));
    }
}
