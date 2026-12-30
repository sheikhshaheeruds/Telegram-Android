package org.telegram.messenger.voip.recording;

final class VideoRecordingTimeline {

    static final long REJECTED = -1;

    private static final long NANOS_PER_MICRO = 1000;

    private final long startNs;
    private long lastMicros = -1;

    VideoRecordingTimeline(long startNs) {
        this.startNs = startNs;
    }

    long next(long timeNs) {
        final long offsetNs = timeNs - startNs;
        if (offsetNs < 0) {
            return REJECTED;
        }
        final long micros = offsetNs / NANOS_PER_MICRO;
        if (micros <= lastMicros) {
            return REJECTED;
        }
        lastMicros = micros;
        return micros * NANOS_PER_MICRO;
    }
}
