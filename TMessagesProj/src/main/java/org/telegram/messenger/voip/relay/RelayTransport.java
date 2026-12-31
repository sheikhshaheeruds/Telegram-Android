package org.telegram.messenger.voip.relay;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.io.InputStream;
import java.io.OutputStream;

public final class RelayTransport {

    public static final byte TYPE_AUDIO = 1;
    public static final byte TYPE_VIDEO = 2;

    private static final String SOCKET_NAME = "org.telegram.relay.bridge";

    public interface Listener {
        void onPacket(byte type, byte[] payload);
    }

    private final Listener listener;
    private final boolean server;
    private volatile boolean running;
    private Thread acceptThread;
    private Thread readThread;
    private LocalServerSocket serverSocket;
    private LocalSocket socket;
    private OutputStream out;
    private final Object writeLock = new Object();

    public RelayTransport(Listener listener) {
        this.listener = listener;
        this.server = !ApplicationLoader.getApplicationId().endsWith(".relay");
    }

    public void start() {
        running = true;
        FileLog.d("RELAY transport start, role=" + (server ? "server" : "client") + " app=" + ApplicationLoader.getApplicationId());
        if (server) {
            acceptThread = new Thread(this::runServer, "RelayServer");
            acceptThread.start();
        } else {
            readThread = new Thread(this::runClient, "RelayClient");
            readThread.start();
        }
    }

    private void runServer() {
        try {
            serverSocket = new LocalServerSocket(SOCKET_NAME);
            FileLog.d("RELAY server listening on " + SOCKET_NAME);
            while (running) {
                final LocalSocket accepted = serverSocket.accept();
                FileLog.d("RELAY server accepted client");
                bind(accepted);
                readLoop();
            }
        } catch (Exception e) {
            FileLog.e("RELAY server error: " + e);
        }
    }

    private void runClient() {
        while (running && socket == null) {
            try {
                final LocalSocket s = new LocalSocket();
                s.connect(new LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT));
                FileLog.d("RELAY client connected to " + SOCKET_NAME);
                bind(s);
            } catch (Exception e) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
        }
        readLoop();
    }

    private void bind(LocalSocket s) throws Exception {
        socket = s;
        synchronized (writeLock) {
            out = s.getOutputStream();
        }
    }

    private void readLoop() {
        try {
            final InputStream in = socket.getInputStream();
            final byte[] header = new byte[5];
            while (running) {
                if (!readFully(in, header, 5)) {
                    break;
                }
                final byte type = header[0];
                final int len = ((header[1] & 0xFF) << 24) | ((header[2] & 0xFF) << 16) | ((header[3] & 0xFF) << 8) | (header[4] & 0xFF);
                if (len < 0 || len > 8 * 1024 * 1024) {
                    FileLog.e("RELAY bad length " + len);
                    break;
                }
                final byte[] payload = new byte[len];
                if (!readFully(in, payload, len)) {
                    break;
                }
                listener.onPacket(type, payload);
            }
        } catch (Exception e) {
            FileLog.e("RELAY read error: " + e);
        }
        FileLog.d("RELAY read loop ended");
    }

    private static boolean readFully(InputStream in, byte[] buffer, int length) throws Exception {
        int offset = 0;
        while (offset < length) {
            final int read = in.read(buffer, offset, length - offset);
            if (read < 0) {
                return false;
            }
            offset += read;
        }
        return true;
    }

    public void send(byte type, byte[] payload) {
        final OutputStream target;
        synchronized (writeLock) {
            target = out;
            if (target == null) {
                return;
            }
            try {
                final int len = payload.length;
                final byte[] header = new byte[]{type, (byte) (len >> 24), (byte) (len >> 16), (byte) (len >> 8), (byte) len};
                target.write(header);
                target.write(payload);
                target.flush();
            } catch (Exception e) {
                FileLog.e("RELAY send error: " + e);
            }
        }
    }

    public void stop() {
        running = false;
        FileLog.d("RELAY transport stop");
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (Exception ignored) {
        }
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (Exception ignored) {
        }
        socket = null;
        serverSocket = null;
        out = null;
    }
}
