package org.telegram.messenger.voip.recording;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import org.webrtc.EglBase;
import org.webrtc.GlRectDrawer;
import org.webrtc.VideoFrame;
import org.webrtc.VideoFrameDrawer;
import org.webrtc.VideoSink;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

public final class RemoteCallRecorder implements VideoSink {

    public interface AudioSource {
        void start();

        byte[] read();

        void stop();
    }

    public interface Listener {
        void onFinished(File file, Exception error);
    }

    private static final int LONG_SIDE = 1280;
    private static final int SHORT_SIDE = 720;
    private static final int VIDEO_BITRATE = 2_500_000;
    private static final int VIDEO_FRAME_RATE = 30;
    private static final int VIDEO_KEY_FRAME_INTERVAL_SECONDS = 2;
    private static final int AUDIO_SAMPLE_RATE = 48000;
    private static final int AUDIO_BITRATE = 64_000;
    private static final int AUDIO_CHUNK_SAMPLES = 1024;
    private static final int MAX_PENDING_FRAMES = 3;
    private static final long AUDIO_TOLERANCE_NS = 100_000_000L;
    private static final long FIRST_FRAME_TIMEOUT_MS = 1000;
    private static final long POLL_INTERVAL_MS = 40;
    private static final long CODEC_WAIT_US = 10_000;
    private static final long CODEC_STALL_TIMEOUT_MS = 2000;
    private static final long MIN_FREE_BYTES = 100L * 1024 * 1024;

    private final File file;
    private final EglBase.Context sharedContext;
    private final AudioSource audioSource;
    private final Listener listener;
    private final HandlerThread thread = new HandlerThread("RemoteCallRecorder");
    private final AtomicInteger pendingFrames = new AtomicInteger();
    private final Runnable pollRunnable = this::poll;
    private final Runnable firstFrameTimeoutRunnable = () -> runGuarded(() -> openEncoders(SHORT_SIDE, LONG_SIDE));

    private Handler handler;
    private volatile boolean stopping;
    private boolean finished;
    private long startNs;

    private MediaMuxer muxer;
    private boolean muxerStarted;
    private EncodedTrack videoTrack;
    private EncodedTrack audioTrack;
    private EglBase eglBase;
    private Surface inputSurface;
    private VideoFrameDrawer frameDrawer;
    private GlRectDrawer glDrawer;
    private int outputWidth;
    private int outputHeight;

    private VideoRecordingTimeline videoTimeline;
    private AudioRecordingTimeline audioTimeline;
    private MonoResampler resampler;
    private int resamplerInputRate;
    private long encodedAudioSamples;

    public RemoteCallRecorder(File file, EglBase.Context sharedContext, AudioSource audioSource, Listener listener) {
        this.file = file;
        this.sharedContext = sharedContext;
        this.audioSource = audioSource;
        this.listener = listener;
    }

    public void start() {
        startNs = System.nanoTime();
        videoTimeline = new VideoRecordingTimeline(startNs);
        audioTimeline = new AudioRecordingTimeline(AUDIO_SAMPLE_RATE, AUDIO_TOLERANCE_NS);
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> runGuarded(audioSource::start));
        handler.postDelayed(firstFrameTimeoutRunnable, FIRST_FRAME_TIMEOUT_MS);
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
    }

    public void stop() {
        if (stopping) {
            return;
        }
        stopping = true;
        final long endNs = System.nanoTime();
        handler.post(() -> runGuarded(() -> finishRecording(endNs)));
    }

    public void showBlack() {
        final long timeNs = System.nanoTime();
        handler.post(() -> runGuarded(() -> {
            if (videoTrack != null) {
                draw(null, timeNs);
            }
        }));
    }

    @Override
    public void onFrame(VideoFrame frame) {
        if (stopping) {
            return;
        }
        if (pendingFrames.incrementAndGet() > MAX_PENDING_FRAMES) {
            pendingFrames.decrementAndGet();
            return;
        }
        final long timeNs = System.nanoTime();
        frame.retain();
        final boolean posted = handler.post(() -> {
            try {
                runGuarded(() -> encodeFrame(frame, timeNs));
            } finally {
                frame.release();
                pendingFrames.decrementAndGet();
            }
        });
        if (!posted) {
            frame.release();
            pendingFrames.decrementAndGet();
        }
    }

    private interface Step {
        void run() throws Exception;
    }

    private void runGuarded(Step step) {
        if (finished) {
            return;
        }
        try {
            step.run();
        } catch (Exception e) {
            finish(e);
        }
    }

    private void encodeFrame(VideoFrame frame, long timeNs) throws IOException {
        final boolean landscape = frame.getRotatedWidth() > frame.getRotatedHeight();
        openEncoders(landscape ? LONG_SIDE : SHORT_SIDE, landscape ? SHORT_SIDE : LONG_SIDE);
        draw(frame, timeNs);
    }

    private void openEncoders(int width, int height) throws IOException {
        if (videoTrack != null) {
            return;
        }
        handler.removeCallbacks(firstFrameTimeoutRunnable);
        outputWidth = width;
        outputHeight = height;
        muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        final MediaFormat audioFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, 1);
        audioFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        audioFormat.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE);
        audioTrack = new EncodedTrack(audioFormat);
        audioTrack.codec.start();

        final MediaFormat videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        videoFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        videoFormat.setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BITRATE);
        videoFormat.setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FRAME_RATE);
        videoFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, VIDEO_KEY_FRAME_INTERVAL_SECONDS);
        videoTrack = new EncodedTrack(videoFormat);
        inputSurface = videoTrack.codec.createInputSurface();
        videoTrack.codec.start();

        eglBase = EglBase.create(sharedContext, EglBase.CONFIG_RECORDABLE);
        eglBase.createSurface(inputSurface);
        eglBase.makeCurrent();
        frameDrawer = new VideoFrameDrawer();
        glDrawer = new GlRectDrawer();
        draw(null, startNs);
    }

    private void draw(VideoFrame frame, long timeNs) {
        final long presentationNs = videoTimeline.next(timeNs);
        if (presentationNs == VideoRecordingTimeline.REJECTED) {
            return;
        }
        GLES20.glViewport(0, 0, outputWidth, outputHeight);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (frame != null) {
            final Letterbox box = Letterbox.fit(frame.getRotatedWidth(), frame.getRotatedHeight(), outputWidth, outputHeight);
            frameDrawer.drawFrame(frame, glDrawer, null, box.x, box.y, box.width, box.height);
        }
        eglBase.swapBuffers(presentationNs);
        videoTrack.drain(0);
    }

    private void poll() {
        runGuarded(() -> {
            if (videoTrack != null) {
                encodePendingAudio();
                videoTrack.drain(0);
                if (file.getParentFile().getUsableSpace() < MIN_FREE_BYTES) {
                    throw new IOException("not enough free space for the recording");
                }
            }
            handler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
        });
    }

    private void encodePendingAudio() throws IOException {
        final byte[] packed = audioSource.read();
        if (packed == null) {
            return;
        }
        final ByteBuffer blocks = ByteBuffer.wrap(packed).order(ByteOrder.LITTLE_ENDIAN);
        while (blocks.hasRemaining()) {
            final long timeNs = blocks.getLong();
            final int sampleRate = blocks.getInt();
            final short[] samples = new short[blocks.getInt()];
            blocks.asShortBuffer().get(samples);
            blocks.position(blocks.position() + samples.length * 2);
            encodeAudioBlock(timeNs, sampleRate, samples);
        }
    }

    private void encodeAudioBlock(long timeNs, int sampleRate, short[] samples) throws IOException {
        if (resampler == null || resamplerInputRate != sampleRate) {
            resampler = new MonoResampler(sampleRate, AUDIO_SAMPLE_RATE);
            resamplerInputRate = sampleRate;
        }
        final short[] output = resampler.resample(samples);
        final long correction = audioTimeline.align(timeNs - startNs, output.length);
        if (correction > 0) {
            encodeSilence(correction);
        }
        final int skipped = (int) Math.max(0, -correction);
        encodeSamples(output, skipped, output.length - skipped);
    }

    private void encodeSilence(long samples) throws IOException {
        final short[] silence = new short[AUDIO_CHUNK_SAMPLES];
        for (long left = samples; left > 0; left -= AUDIO_CHUNK_SAMPLES) {
            encodeSamples(silence, 0, (int) Math.min(left, AUDIO_CHUNK_SAMPLES));
        }
    }

    private void encodeSamples(short[] samples, int offset, int count) throws IOException {
        while (count > 0) {
            final int index = dequeueAudioInput();
            final ByteBuffer input = audioTrack.codec.getInputBuffer(index);
            input.clear();
            final int size = Math.min(count, input.remaining() / 2);
            input.order(ByteOrder.nativeOrder()).asShortBuffer().put(samples, offset, size);
            audioTrack.codec.queueInputBuffer(index, 0, size * 2, encodedAudioTimeUs(), 0);
            encodedAudioSamples += size;
            offset += size;
            count -= size;
            audioTrack.drain(0);
        }
    }

    private int dequeueAudioInput() throws IOException {
        final long deadline = SystemClock.elapsedRealtime() + CODEC_STALL_TIMEOUT_MS;
        while (SystemClock.elapsedRealtime() < deadline) {
            final int index = audioTrack.codec.dequeueInputBuffer(CODEC_WAIT_US);
            if (index >= 0) {
                return index;
            }
            audioTrack.drain(0);
        }
        throw new IOException("audio encoder stalled");
    }

    private long encodedAudioTimeUs() {
        return encodedAudioSamples * 1_000_000L / AUDIO_SAMPLE_RATE;
    }

    private void finishRecording(long endNs) throws IOException {
        openEncoders(SHORT_SIDE, LONG_SIDE);
        encodePendingAudio();
        encodeSilence(audioTimeline.padTo(endNs - startNs));
        audioTrack.codec.queueInputBuffer(dequeueAudioInput(), 0, 0, encodedAudioTimeUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        videoTrack.codec.signalEndOfInputStream();
        final long deadline = SystemClock.elapsedRealtime() + CODEC_STALL_TIMEOUT_MS;
        while (!audioTrack.ended || !videoTrack.ended) {
            if (SystemClock.elapsedRealtime() > deadline) {
                throw new IOException("encoders did not finish");
            }
            audioTrack.drain(CODEC_WAIT_US);
            videoTrack.drain(CODEC_WAIT_US);
        }
        finish(null);
    }

    private void finish(Exception error) {
        finished = true;
        stopping = true;
        handler.removeCallbacks(pollRunnable);
        handler.removeCallbacks(firstFrameTimeoutRunnable);
        releaseQuietly(audioSource::stop);
        if (frameDrawer != null) {
            releaseQuietly(frameDrawer::release);
        }
        if (glDrawer != null) {
            releaseQuietly(glDrawer::release);
        }
        if (eglBase != null) {
            releaseQuietly(eglBase::release);
        }
        if (videoTrack != null) {
            releaseQuietly(videoTrack.codec::release);
        }
        if (audioTrack != null) {
            releaseQuietly(audioTrack.codec::release);
        }
        if (inputSurface != null) {
            releaseQuietly(inputSurface::release);
        }
        final boolean saved = muxerStarted && releaseQuietly(muxer::stop);
        if (muxer != null) {
            releaseQuietly(muxer::release);
        }
        if (!saved) {
            file.delete();
        }
        thread.quitSafely();
        listener.onFinished(saved ? file : null, error);
    }

    private static boolean releaseQuietly(Runnable release) {
        try {
            release.run();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void startMuxerWhenReady() {
        if (muxerStarted || videoTrack == null || audioTrack == null || videoTrack.format == null || audioTrack.format == null) {
            return;
        }
        videoTrack.muxerIndex = muxer.addTrack(videoTrack.format);
        audioTrack.muxerIndex = muxer.addTrack(audioTrack.format);
        muxer.start();
        muxerStarted = true;
        videoTrack.writeWaitingSamples();
        audioTrack.writeWaitingSamples();
    }

    private static final class EncodedSample {
        final ByteBuffer data;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        EncodedSample(ByteBuffer source, MediaCodec.BufferInfo sourceInfo) {
            data = ByteBuffer.allocateDirect(sourceInfo.size);
            data.put(source);
            data.flip();
            info.set(0, sourceInfo.size, sourceInfo.presentationTimeUs, sourceInfo.flags);
        }
    }

    private final class EncodedTrack {
        final MediaCodec codec;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final ArrayList<EncodedSample> waitingSamples = new ArrayList<>();
        MediaFormat format;
        int muxerIndex;
        boolean ended;

        EncodedTrack(MediaFormat encoderFormat) throws IOException {
            codec = MediaCodec.createEncoderByType(encoderFormat.getString(MediaFormat.KEY_MIME));
            try {
                codec.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            } catch (RuntimeException e) {
                codec.release();
                throw e;
            }
        }

        void drain(long timeoutUs) {
            while (!ended) {
                final int index = codec.dequeueOutputBuffer(info, timeoutUs);
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    return;
                }
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    format = codec.getOutputFormat();
                    startMuxerWhenReady();
                } else if (index >= 0) {
                    writeOutput(index);
                }
            }
        }

        void writeWaitingSamples() {
            for (EncodedSample sample : waitingSamples) {
                muxer.writeSampleData(muxerIndex, sample.data, sample.info);
            }
            waitingSamples.clear();
        }

        private void writeOutput(int index) {
            final boolean isConfig = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
            if (info.size > 0 && !isConfig) {
                final ByteBuffer data = codec.getOutputBuffer(index);
                data.position(info.offset);
                data.limit(info.offset + info.size);
                if (muxerStarted) {
                    muxer.writeSampleData(muxerIndex, data, info);
                } else {
                    waitingSamples.add(new EncodedSample(data, info));
                }
            }
            ended = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            codec.releaseOutputBuffer(index, false);
        }
    }
}
