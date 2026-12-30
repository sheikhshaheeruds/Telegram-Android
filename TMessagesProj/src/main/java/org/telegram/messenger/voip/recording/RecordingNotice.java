package org.telegram.messenger.voip.recording;

public final class RecordingNotice {

    private RecordingNotice() {
    }

    public static String compose(String statement, String note) {
        if (statement == null || statement.trim().isEmpty()) {
            throw new IllegalArgumentException("recording statement is empty");
        }
        final String trimmedNote = note == null ? "" : note.trim();
        return trimmedNote.isEmpty() ? statement : statement + "\n\n" + trimmedNote;
    }
}
