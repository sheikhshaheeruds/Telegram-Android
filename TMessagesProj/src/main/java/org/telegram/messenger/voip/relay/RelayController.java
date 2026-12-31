package org.telegram.messenger.voip.relay;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.voip.NativeInstance;

public final class RelayController {

    public static boolean RELAY_MODE = true;

    private static RelayController instance;

    private RelayTransport transport;
    private Thread sendThread;
    private volatile boolean running;
    private long sentBytes;
    private long receivedBytes;
    private long lastLogMs;

    public static synchronized RelayController getInstance() {
        if (instance == null) {
            instance = new RelayController();
        }
        return instance;
    }

    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        FileLog.d("RELAY controller start");
        NativeInstance.setRemoteAudioTapEnabled(true);
        transport = new RelayTransport(this::onPacket);
        transport.start();
        sendThread = new Thread(this::sendLoop, "RelaySend");
        sendThread.start();
    }

    private void sendLoop() {
        while (running) {
            try {
                final byte[] packed = NativeInstance.readRemoteAudioTap();
                if (packed != null && packed.length > 0 && transport != null) {
                    transport.send(RelayTransport.TYPE_AUDIO, packed);
                    sentBytes += packed.length;
                }
                final long now = System.currentTimeMillis();
                if (now - lastLogMs > 2000) {
                    lastLogMs = now;
                    FileLog.d("RELAY audio sent=" + sentBytes + "B received=" + receivedBytes + "B");
                }
                Thread.sleep(20);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                FileLog.e("RELAY send loop error: " + e);
            }
        }
    }

    private void onPacket(byte type, byte[] payload) {
        if (type == RelayTransport.TYPE_AUDIO) {
            receivedBytes += payload.length;
            NativeInstance.pushRelayAudio(payload);
        }
    }

    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        FileLog.d("RELAY controller stop, sent=" + sentBytes + "B received=" + receivedBytes + "B");
        if (sendThread != null) {
            sendThread.interrupt();
            sendThread = null;
        }
        if (transport != null) {
            transport.stop();
            transport = null;
        }
        NativeInstance.setRemoteAudioTapEnabled(false);
        sentBytes = 0;
        receivedBytes = 0;
    }
}
