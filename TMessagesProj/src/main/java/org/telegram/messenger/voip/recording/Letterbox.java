package org.telegram.messenger.voip.recording;

final class Letterbox {

    final int x;
    final int y;
    final int width;
    final int height;

    private Letterbox(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    static Letterbox fit(int sourceWidth, int sourceHeight, int outputWidth, int outputHeight) {
        final double scale = Math.min((double) outputWidth / sourceWidth, (double) outputHeight / sourceHeight);
        final int width = toEven(sourceWidth * scale);
        final int height = toEven(sourceHeight * scale);
        return new Letterbox((outputWidth - width) / 2, (outputHeight - height) / 2, width, height);
    }

    private static int toEven(double size) {
        return Math.max(2, (int) Math.round(size) / 2 * 2);
    }
}
