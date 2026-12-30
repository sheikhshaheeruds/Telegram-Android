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
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.voip.NativeInstance;
import org.telegram.messenger.voip.VideoCapturerDevice;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;

public final class CallRecordingController implements NotificationCenter.NotificationCenterDelegate {

    private static final String DIRECTORY = "call_recordings";
    private static final String MIME_TYPE = "video/mp4";
    private static final String NOTICE_TOKEN_PARAM = "call_recording_notice";
    private static final long NOTICE_TIMEOUT_MS = 15_000;

    private final VoIPService service;
    private final int account;
    private final RecordingNoticeGate noticeGate = new RecordingNoticeGate();
    private RemoteCallRecorder recorder;

    public CallRecordingController(VoIPService service, int account) {
        this.service = service;
        this.account = account;
    }

    public boolean isRecording() {
        return recorder != null;
    }

    public boolean isSendingNotice() {
        return noticeGate.isPending();
    }

    public void sendNoticeAndRecord(String note) {
        if (isRecording() || !service.canRecordRemote()) {
            return;
        }
        final String token = noticeGate.begin();
        if (token == null) {
            return;
        }
        final NotificationCenter notificationCenter = NotificationCenter.getInstance(account);
        notificationCenter.addObserver(this, NotificationCenter.didReceiveNewMessages);
        notificationCenter.addObserver(this, NotificationCenter.messageReceivedByServer);
        notificationCenter.addObserver(this, NotificationCenter.messageSendError);

        final HashMap<String, String> params = new HashMap<>();
        params.put(NOTICE_TOKEN_PARAM, token);
        final String text = RecordingNotice.compose(LocaleController.getString(R.string.CallRecordingNotice), note);
        SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(text, service.getUser().id, null, null, null, false, null, null, params, true, 0, 0, null, false));

        AndroidUtilities.runOnUIThread(() -> {
            if (noticeGate.cancel(token)) {
                onNoticeFailed();
            }
        }, NOTICE_TIMEOUT_MS);
        service.notifyRemoteRecordingChanged();
    }

    public void stop() {
        if (noticeGate.isPending()) {
            noticeGate.reset();
            removeObservers();
        }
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

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didReceiveNewMessages) {
            for (MessageObject message : (ArrayList<MessageObject>) args[1]) {
                noticeGate.onQueued(getNoticeToken(message.messageOwner), message.getId());
            }
        } else if (id == NotificationCenter.messageReceivedByServer) {
            if (noticeGate.onDelivered(getNoticeToken((TLRPC.Message) args[2]))) {
                removeObservers();
                startRecording();
            }
        } else if (id == NotificationCenter.messageSendError) {
            if (noticeGate.onFailed((Integer) args[0])) {
                onNoticeFailed();
            }
        }
    }

    private static String getNoticeToken(TLRPC.Message message) {
        return message == null || message.params == null ? null : message.params.get(NOTICE_TOKEN_PARAM);
    }

    private void onNoticeFailed() {
        removeObservers();
        showToast(R.string.CallRecordingNoticeFailed);
        service.notifyRemoteRecordingChanged();
    }

    private void removeObservers() {
        final NotificationCenter notificationCenter = NotificationCenter.getInstance(account);
        notificationCenter.removeObserver(this, NotificationCenter.didReceiveNewMessages);
        notificationCenter.removeObserver(this, NotificationCenter.messageReceivedByServer);
        notificationCenter.removeObserver(this, NotificationCenter.messageSendError);
    }

    private void startRecording() {
        final File directory = new File(ApplicationLoader.getFilesDirFixed(), DIRECTORY);
        if (!service.canRecordRemote() || !directory.isDirectory() && !directory.mkdirs()) {
            showToast(R.string.CallRecordingFailed);
            service.notifyRemoteRecordingChanged();
            return;
        }
        final String name = "call_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".mp4";
        final RemoteCallRecorder[] started = new RemoteCallRecorder[1];
        started[0] = new RemoteCallRecorder(new File(directory, name), VideoCapturerDevice.getEglBase().getEglBaseContext(), new NativeAudioSource(),
            (file, error) -> AndroidUtilities.runOnUIThread(() -> onRecorderFinished(started[0], file, error)));
        recorder = started[0];
        recorder.start();
        service.addRemoteVideoSink(recorder);
        service.notifyRemoteRecordingChanged();
    }

    private void onRecorderFinished(RemoteCallRecorder finished, File file, Exception error) {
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
        showToast(error == null ? R.string.CallRecordingSaved : R.string.CallRecordingInterrupted);
        showSavedNotification(file);
    }

    private static void showToast(int text) {
        Toast.makeText(ApplicationLoader.applicationContext, LocaleController.getString(text), Toast.LENGTH_LONG).show();
    }

    private static void showSavedNotification(File file) {
        final Context context = ApplicationLoader.applicationContext;
        try {
            final Uri uri = FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file);
            final Intent share = new Intent(Intent.ACTION_SEND)
                .setType(MIME_TYPE)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            share.setClipData(ClipData.newRawUri(null, uri));
            final Intent chooser = Intent.createChooser(share, LocaleController.getString(R.string.CallRecordingShare))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            final int id = file.getName().hashCode();
            NotificationsController.checkOtherNotificationsChannel();
            final Notification notification = new NotificationCompat.Builder(context, NotificationsController.OTHER_NOTIFICATIONS_CHANNEL)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(LocaleController.getString(R.string.CallRecordingSaved))
                .setContentText(LocaleController.getString(R.string.CallRecordingShare))
                .setContentIntent(PendingIntent.getActivity(context, id, chooser, PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build();
            ((NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE)).notify(DIRECTORY, id, notification);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    private static final class NativeAudioSource implements RemoteCallRecorder.AudioSource {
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
