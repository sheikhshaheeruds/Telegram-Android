package org.telegram.messenger.voip.recording;

import java.util.Arrays;

final class MonoResampler {

    private final int inputRate;
    private final int outputRate;
    private long position;
    private short previous;

    MonoResampler(int inputRate, int outputRate) {
        this.inputRate = inputRate;
        this.outputRate = outputRate;
        this.position = outputRate;
    }

    short[] resample(short[] input) {
        if (inputRate == outputRate || input.length == 0) {
            return input;
        }
        final long end = (long) input.length * outputRate;
        final short[] output = new short[(int) (end / inputRate) + 1];
        int count = 0;
        while (position <= end) {
            final int index = (int) (position / outputRate);
            final int fraction = (int) (position % outputRate);
            final int from = index == 0 ? previous : input[index - 1];
            final int to = fraction == 0 ? from : input[index];
            output[count++] = (short) (from + (long) (to - from) * fraction / outputRate);
            position += inputRate;
        }
        position -= end;
        previous = input[input.length - 1];
        return Arrays.copyOf(output, count);
    }
}
