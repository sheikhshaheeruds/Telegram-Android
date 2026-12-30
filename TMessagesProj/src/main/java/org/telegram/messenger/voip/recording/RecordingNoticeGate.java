package org.telegram.messenger.voip.recording;

import java.util.UUID;

public final class RecordingNoticeGate {

    private String pendingToken;
    private Integer pendingMessageId;

    public String begin() {
        if (isPending()) {
            return null;
        }
        pendingToken = UUID.randomUUID().toString();
        return pendingToken;
    }

    public boolean isPending() {
        return pendingToken != null;
    }

    public void onQueued(String token, int messageId) {
        if (matches(token)) {
            pendingMessageId = messageId;
        }
    }

    public boolean onDelivered(String token) {
        return close(matches(token));
    }

    public boolean onFailed(int messageId) {
        return close(pendingMessageId != null && pendingMessageId == messageId);
    }

    public boolean cancel(String token) {
        return close(matches(token));
    }

    public void reset() {
        pendingToken = null;
        pendingMessageId = null;
    }

    private boolean matches(String token) {
        return pendingToken != null && pendingToken.equals(token);
    }

    private boolean close(boolean matched) {
        if (matched) {
            reset();
        }
        return matched;
    }
}
