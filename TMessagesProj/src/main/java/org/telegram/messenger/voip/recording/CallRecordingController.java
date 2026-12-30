
package org.telegram.messenger.voip.recording;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.FileProvider;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.voip.NativeInstance;
import org.telegram.messenger.voip.VideoCapturerDevice;
import org.telegram.messenger.voip.VoIPService;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class CallRecordingController {

    private static final String DIRECTORY = "call_recordings";
    private static final String MIME_TYPE = "video/mp4";

    private final VoIPService service;
    private final int account;
    private RemoteCallRecorder recorder;

    public CallRecordingController(VoIPService service, int account) {
        this.service = service;
        this.account = account;
    }

    public boolean isRecording() {
        return recorder != null;
    }

    public boolean isSendingNotice() {
        return false;
    }

    // Compatibility entry point.
    // Call only after the in-call consent flow succeeds.
    public void sendNoticeAndRecord(String note) {
        startRecording();
    }

    public void stop() {
        if (recorder != null) {
            service.removeRemoteVideoSink(recorder);
            recorder.stop();
            recorder = null;
        }
        service.notifyRemoteRecordingChanged();
    }

    public void onRemoteVideoStopped() {
        if (recorder != null) {
            recorder.showBlack();
        }
    }

    // Recording notice and acknowledgement are handled
    // externally by the call screen.
    public void startRecording() {
        if (isRecording()) {
            return;
        }

        final File directory = new File(
            ApplicationLoader.getFilesDirFixed(),
            DIRECTORY
        );

        if (!service.canRecordRemote()
                || !directory.isDirectory() && !directory.mkdirs()) {
            showToast(R.string.CallRecordingFailed);
            service.notifyRemoteRecordingChanged();
            return;
        }

        final String name = "call_" + new SimpleDateFormat(
            "yyyyMMdd_HHmmss_SSS",
            Locale.US
        ).format(new Date()) + ".mp4";

        final RemoteCallRecorder[] started = new RemoteCallRecorder[1];

        started[0] = new RemoteCallRecorder(
            new File(directory, name),
            VideoCapturerDevice.getEglBase().getEglBaseContext(),
            new NativeAudioSource(),
            (file, error) -> AndroidUtilities.runOnUIThread(
                () -> onRecorderFinished(started[0], file, error)
            )
        );

        recorder = started[0];
        recorder.start();
        service.addRemoteVideoSink(recorder);
        service.notifyRemoteRecordingChanged();
    }

    private void onRecorderFinished(
            RemoteCallRecorder finished,
            File file,
            Exception error) {

        if (error != null) {
            FileLog.e(error);
        }

        if (recorder == finished) {
            service.removeRemoteVideoSink(finished);
            recorder = null;
            service.notifyRemoteRecordingChanged();
        }

        if (file == null) {
            showToast(R.string.CallRecordingFailed);
            return;
        }

        showToast(error == null
            ? R.string.CallRecordingSaved
            : R.string.CallRecordingInterrupted);

        showSavedNotification(file);
    }

    private static void showToast(int text) {
        Toast.makeText(
            ApplicationLoader.applicationContext,
            LocaleController.getString(text),
            Toast.LENGTH_LONG
        ).show();
    }

    private static void showSavedNotification(File file) {
        final Context context = ApplicationLoader.applicationContext;

        try {
            final Uri uri = FileProvider.getUriForFile(
                context,
                ApplicationLoader.getApplicationId() + ".provider",
                file
            );

            final Intent share = new Intent(Intent.ACTION_SEND)
                .setType(MIME_TYPE)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            share.setClipData(ClipData.newRawUri(null, uri));

            final Intent chooser = Intent.createChooser(
                share,
                LocaleController.getString(R.string.CallRecordingShare)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            final int id = file.getName().hashCode();

            NotificationsController.checkOtherNotificationsChannel();

            final Notification notification =
                new NotificationCompat.Builder(
                    context,
                    NotificationsController.OTHER_NOTIFICATIONS_CHANNEL
                )
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(
                    LocaleController.getString(R.string.CallRecordingSaved)
                )
                .setContentText(
                    LocaleController.getString(R.string.CallRecordingShare)
                )
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        id,
                        chooser,
                        PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .setAutoCancel(true)
                .build();

            ((NotificationManager) context.getSystemService(
                Context.NOTIFICATION_SERVICE
            )).notify(DIRECTORY, id, notification);

        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static final class NativeAudioSource
            implements RemoteCallRecorder.AudioSource {

        @Override
        public void start() {
            NativeInstance.setRemoteAudioTapEnabled(true);
        }

        @Override
        public byte[] read() {
            return NativeInstance.readRemoteAudioTap();
        }

        @Override
        public void stop() {
            NativeInstance.setRemoteAudioTapEnabled(false);
        }
    }
}
