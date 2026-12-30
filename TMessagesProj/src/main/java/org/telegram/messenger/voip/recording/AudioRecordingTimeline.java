package org.telegram.messenger.voip.recording;

final class AudioRecordingTimeline {

    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final int sampleRate;
    private final long toleranceSamples;
    private long writtenSamples;

    AudioRecordingTimeline(int sampleRate, long toleranceNs) {
        this.sampleRate = sampleRate;
        this.toleranceSamples = toSamples(toleranceNs);
    }

    long align(long offsetNs, int samples) {
        long correction = toSamples(offsetNs) - writtenSamples;
        if (Math.abs(correction) <= toleranceSamples) {
            correction = 0;
        }
        correction = Math.max(correction, -samples);
        writtenSamples += correction > 0 ? correction + samples : samples + correction;
        return correction;
    }

    long padTo(long offsetNs) {
        final long silence = Math.max(0, toSamples(offsetNs) - writtenSamples);
        writtenSamples += silence;
        return silence;
    }

    long writtenSamples() {
        return writtenSamples;
    }

    private long toSamples(long timeNs) {
        return timeNs / NANOS_PER_SECOND * sampleRate + timeNs % NANOS_PER_SECOND * sampleRate / NANOS_PER_SECOND;
    }
}
