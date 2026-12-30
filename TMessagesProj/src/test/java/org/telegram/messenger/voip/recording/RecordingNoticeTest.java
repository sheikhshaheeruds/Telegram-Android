package org.telegram.messenger.voip.recording;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RecordingNoticeTest {

    private static final String STATEMENT = "I'm recording this call.";

    @Test
    public void statementIsSentWithoutANote() {
        assertEquals(STATEMENT, RecordingNotice.compose(STATEMENT, null));
        assertEquals(STATEMENT, RecordingNotice.compose(STATEMENT, " \n "));
    }

    @Test
    public void noteFollowsTheStatement() {
        assertEquals(STATEMENT + "\n\nFor my notes", RecordingNotice.compose(STATEMENT, "  For my notes "));
    }

    @Test(expected = IllegalArgumentException.class)
    public void blankStatementIsRefused() {
        RecordingNotice.compose("  ", "note");
    }
}
