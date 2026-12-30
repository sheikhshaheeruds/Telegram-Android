package org.telegram.messenger.voip.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RecordingNoticeGateTest {

    private final RecordingNoticeGate gate = new RecordingNoticeGate();

    @Test
    public void deliveredNoticeOpensTheGateOnce() {
        final String token = gate.begin();
        assertTrue(gate.isPending());
        assertTrue(gate.onDelivered(token));
        assertFalse(gate.isPending());
        assertFalse(gate.onDelivered(token));
    }

    @Test
    public void otherMessagesDoNotOpenTheGate() {
        gate.begin();
        assertFalse(gate.onDelivered(null));
        assertFalse(gate.onDelivered("other"));
        assertTrue(gate.isPending());
    }

    @Test
    public void nothingOpensTheGateBeforeANotice() {
        assertFalse(gate.onDelivered(null));
        assertFalse(gate.onDelivered("other"));
    }

    @Test
    public void failedNoticeClosesTheGate() {
        final String token = gate.begin();
        gate.onQueued(token, -7);
        assertFalse(gate.onFailed(-8));
        assertTrue(gate.onFailed(-7));
        assertFalse(gate.onDelivered(token));
    }

    @Test
    public void messageQueuedByOthersIsNotTracked() {
        gate.begin();
        gate.onQueued("other", -9);
        assertFalse(gate.onFailed(-9));
    }

    @Test
    public void lateDeliveryAfterCancelIsIgnored() {
        final String token = gate.begin();
        assertTrue(gate.cancel(token));
        assertFalse(gate.cancel(token));
        assertFalse(gate.onDelivered(token));
    }

    @Test
    public void staleTimeoutDoesNotCancelANewNotice() {
        final String first = gate.begin();
        gate.cancel(first);
        final String second = gate.begin();
        assertFalse(gate.cancel(first));
        assertTrue(gate.onDelivered(second));
    }

    @Test
    public void resetForgetsThePendingNotice() {
        final String token = gate.begin();
        gate.onQueued(token, -7);
        gate.reset();
        assertFalse(gate.isPending());
        assertFalse(gate.onDelivered(token));
        assertFalse(gate.onFailed(-7));
    }

    @Test
    public void secondNoticeIsRefusedWhileOneIsPending() {
        gate.begin();
        assertEquals(null, gate.begin());
    }
}
