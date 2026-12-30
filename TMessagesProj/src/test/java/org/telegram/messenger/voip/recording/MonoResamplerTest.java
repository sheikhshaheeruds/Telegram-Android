package org.telegram.messenger.voip.recording;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MonoResamplerTest {

    @Test
    public void equalRatesPassThrough() {
        assertArrayEquals(new short[]{1, -2, 3}, new MonoResampler(48000, 48000).resample(new short[]{1, -2, 3}));
    }

    @Test
    public void sampleCountIsKeptAcrossBlocks() {
        for (int rate : new int[]{8000, 16000, 44100, 96000}) {
            final MonoResampler resampler = new MonoResampler(rate, 48000);
            int produced = 0;
            for (int i = 0; i < 100; i++) {
                produced += resampler.resample(new short[rate / 100]).length;
            }
            assertEquals("rate " + rate, 48000, produced, 6);
        }
    }

    @Test
    public void rampStaysContinuousAtBlockBorders() {
        final MonoResampler resampler = new MonoResampler(16000, 48000);
        int value = 0;
        int previous = 6;
        for (int block = 0; block < 10; block++) {
            final short[] in = new short[160];
            for (int i = 0; i < in.length; i++) {
                in[i] = (short) (value += 9);
            }
            for (short out : resampler.resample(in)) {
                assertEquals(3, out - previous, 1);
                previous = out;
            }
        }
        assertEquals(value, previous, 9);
    }

    @Test
    public void emptyBlockProducesNothing() {
        assertEquals(0, new MonoResampler(16000, 48000).resample(new short[0]).length);
    }
}
