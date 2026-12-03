package com.mikael.minebot;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/** Embeds nodejs-mobile in this app process and bridges JSON Lines over authenticated loopback. */
public final class AndroidNodeRuntime implements AutoCloseable {
    private static final String ASSET_ROOT = "nodejs-project";
    private static final String EXPECTED_RUNTIME_VERSION = "nodejs-mobile-24.20.0-0";
    private static final int MAX_LINE_BYTES = 64 * 1024;
    private static final int ACCEPT_TIMEOUT_MS = 30_000;
    private static final int STOP_GRACE_MS = 10_000;
    private static final byte[] HELLO_ACK = "{\"type\":\"hello_ack\"}\n".getBytes(StandardCharsets.UTF_8);
    // node::Start owns process-global Node state; prevent separate runtime instances from invoking it twice.
    private static final AtomicBoolean NODE_CLAIMED = new AtomicBoolean(false);

    static {
        System.loadLibrary("node");
        System.loadLibrary("minebot_node_bridge");
    }

    public interface Listener {
        /** The Node process loaded Mineflayer and is ready to receive engine JSONL commands. */
        void onReady();
        /** One response or asynchronous engine event, encoded as a single JSON object. */
        void onMessage(String jsonLine);
        /** A stable, non-sensitive error identifier; never includes arbitrary Node error text. */
        void onError(String code);
        /** Called when the embedded Node event loop exits. */
        void onStopped(int exitCode);
    }

    private final Context appContext;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean errorDelivered = new AtomicBoolean(false);
    private final AtomicBoolean stoppedDelivered = new AtomicBoolean(false);
    private final AtomicBoolean readyDelivered = new AtomicBoolean(false);
    private final Object writeLock = new Object();

    private volatile boolean stopRequested;
    private volatile boolean ready;
    private volatile Socket peer;
    private volatile ServerSocket server;
    private volatile Thread nodeThread;
    private volatile OutputStream peerOutput;
    private volatile int nativeExitCode = -1;

    public AndroidNodeRuntime(Context context, Listener listener) {
        if (context == null) throw new IllegalArgumentException("context não pode ser nulo");
        if (listener == null) throw new IllegalArgumentException("listener não pode ser nulo");
        this.appContext = context.getApplicationContext();
        this.listener = listener;
    }

    /** Starts at most once per instance. Node itself is a process singleton and cannot be restarted. */
    public void start() {
        if (!started.compareAndSet(false, true)) throw new IllegalStateException("Runtime já iniciado.");
        Thread host = new Thread(this::runHost, "minebot-node-host");
        host.start();
    }

    /** Sends a single engine JSONL command. Returns false unless the authenticated bridge is ready. */
    public boolean send(String jsonLine) {
        if (jsonLine == null) return false;
        byte[] bytes = jsonLine.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > MAX_LINE_BYTES || jsonLine.indexOf('\n') >= 0 || jsonLine.indexOf('\r') >= 0) return false;
        OutputStream output = peerOutput;
        if (!ready || output == null || stopRequested) return false;
        synchronized (writeLock) {
            try {
                output.write(bytes);
                output.write('\n');
                output.flush();
                return true;
            } catch (IOException failure) {
                return false;
            }
        }
    }

    /** Sends EOF to the JSONL input; the engine then stops all bots before Node exits. */
    public void stop() {
        stopRequested = true;
        ready = false;
        Socket connected = peer;
        if (connected != null) {
            try {
                synchronized (writeLock) { connected.shutdownOutput(); }
            } catch (IOException ignored) { closeQuietly(connected); }
            Thread watchdog = new Thread(() -> {
                try { Thread.sleep(STOP_GRACE_MS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                Socket stillOpen = peer;
                if (stillOpen != null && stillOpen.isConnected() && !stillOpen.isClosed()) closeQuietly(stillOpen);
            }, "minebot-node-stop-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
        } else {
            closeQuietly(server);
        }
    }

    @Override public void close() { stop(); }

    private void runHost() {
        int exitCode = -1;
        try {
            File project = prepareProject();
            if (stopRequested) return;

            byte[] tokenBytes = new byte[32];
            new SecureRandom().nextBytes(tokenBytes);
            String token = Base64.encodeToString(tokenBytes,
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            String expectedHello = "{\"type\":\"hello\",\"token\":\"" + token + "\"}";

            ServerSocket listenerSocket = new ServerSocket();
            server = listenerSocket;
            listenerSocket.setReuseAddress(false);
            listenerSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 4);
            listenerSocket.setSoTimeout(ACCEPT_TIMEOUT_MS);
            final int port = listenerSocket.getLocalPort();
            final String entry = new File(project, "src/android-main.mjs").getAbsolutePath();
            final String projectPath = project.getAbsolutePath();

            Thread embedded = new Thread(() -> {
                if (!NODE_CLAIMED.compareAndSet(false, true)) {
                    nativeExitCode = -11;
                    reportError("NODE_ALREADY_STARTED");
                    closeQuietly(server);
                    return;
                }
                int result;
                try {
                    result = nativeStart(new String[]{"node", entry, Integer.toString(port), token}, projectPath);
                } catch (Throwable failure) {
                    result = -10;
                }
                nativeExitCode = result;
                closeQuietly(server);
            }, "minebot-node-runtime");
            embedded.setDaemon(true);
            nodeThread = embedded;
            embedded.start();

            Socket authenticated = acceptAuthenticated(listenerSocket, expectedHello);
            if (authenticated == null) {
                if (!stopRequested) reportError("NODE_BRIDGE_TIMEOUT");
                return;
            }
            peer = authenticated;
            closeQuietly(listenerSocket);
            server = null;
            authenticated.setTcpNoDelay(true);
            authenticated.setKeepAlive(true);
            peerOutput = authenticated.getOutputStream();
            synchronized (writeLock) {
                peerOutput.write(HELLO_ACK);
                peerOutput.flush();
            }
            // A concurrent stop() may have run between accept() and publishing the socket.
            if (stopRequested) {
                try { authenticated.shutdownOutput(); } catch (IOException ignored) { }
            }

            InputStream input = authenticated.getInputStream();
            String line;
            while ((line = readBoundedLine(input, MAX_LINE_BYTES)) != null) {
                if ("{\"type\":\"bridge\",\"state\":\"ready\"}".equals(line)) {
                    ready = true;
                    if (readyDelivered.compareAndSet(false, true)) mainHandler.post(listener::onReady);
                } else {
                    final String message = line;
                    mainHandler.post(() -> listener.onMessage(message));
                }
            }
            try { authenticated.shutdownOutput(); } catch (IOException ignored) { }
            closeQuietly(authenticated);
            Thread runtimeThread = nodeThread;
            if (runtimeThread != null) runtimeThread.join(5_000);
            exitCode = nativeExitCode;
            if (exitCode == -1 && !stopRequested) reportError("NODE_EXITED_EARLY");
        } catch (IOException failure) {
            if (!stopRequested) reportError("NODE_BRIDGE_IO");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (!stopRequested) reportError("NODE_HOST_INTERRUPTED");
        } catch (SecurityException failure) {
            if (!stopRequested) reportError("NODE_ASSET_ACCESS_DENIED");
        } finally {
            closeQuietly(peer);
            closeQuietly(server);
            peer = null;
            peerOutput = null;
            ready = false;
            if (nodeThread != null && nodeThread.isAlive()) {
                try { nodeThread.join(1_000); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            final int result = nativeExitCode != -1 ? nativeExitCode : exitCode;
            if (stoppedDelivered.compareAndSet(false, true)) mainHandler.post(() -> listener.onStopped(result));
        }
    }

    private Socket acceptAuthenticated(ServerSocket listenerSocket, String expectedHello) throws IOException {
        final byte[] expected = expectedHello.getBytes(StandardCharsets.UTF_8);
        while (!stopRequested) {
            final Socket candidate;
            try {
                candidate = listenerSocket.accept();
            } catch (java.net.SocketTimeoutException timeout) {
                return null;
            } catch (IOException closed) {
                if (stopRequested) return null;
                throw closed;
            }
            candidate.setSoTimeout(5_000);
            try {
                byte[] hello = readBoundedBytes(candidate.getInputStream(), 1024);
                if (hello != null && MessageDigest.isEqual(expected, hello)) {
                    candidate.setSoTimeout(0);
                    return candidate;
                }
            } catch (IOException ignored) {
                // Reject unauthenticated local peers without exposing the one-run token.
            }
            closeQuietly(candidate);
        }
        return null;
    }

    private File prepareProject() throws IOException {
        File files = appContext.getFilesDir();
        File installed = new File(files, ASSET_ROOT);
        File marker = new File(installed, "runtime-version.txt");
        if (marker.isFile() && EXPECTED_RUNTIME_VERSION.equals(readSmallText(marker))) return installed;

        AssetManager assets = appContext.getAssets();
        String[] entries = assets.list(ASSET_ROOT);
        if (entries == null || entries.length == 0) throw new IOException("assets missing");
        File staging = new File(files, ".nodejs-project-stage");
        deleteTree(staging);
        if (!staging.mkdirs() && !staging.isDirectory()) throw new IOException("stage unavailable");
        copyAssetTree(assets, ASSET_ROOT, staging);
        File stagedMarker = new File(staging, "runtime-version.txt");
        if (!stagedMarker.isFile() || !EXPECTED_RUNTIME_VERSION.equals(readSmallText(stagedMarker))) {
            deleteTree(staging);
            throw new IOException("runtime version mismatch");
        }

        File backup = new File(files, ".nodejs-project-previous");
        deleteTree(backup);
        if (installed.exists() && !installed.renameTo(backup)) {
            deleteTree(staging);
            throw new IOException("cannot stage runtime update");
        }
        if (!staging.renameTo(installed)) {
            if (backup.exists()) backup.renameTo(installed);
            deleteTree(staging);
            throw new IOException("cannot install runtime assets");
        }
        deleteTree(backup);
        return installed;
    }

    private static void copyAssetTree(AssetManager assets, String assetPath, File target) throws IOException {
        String[] children = assets.list(assetPath);
        if (children != null && children.length > 0) {
            if (!target.exists() && !target.mkdirs()) throw new IOException("cannot create asset directory");
            for (String child : children) {
                if (child.equals(".") || child.equals("..") || child.contains("/")) throw new IOException("invalid asset path");
                copyAssetTree(assets, assetPath + "/" + child, new File(target, child));
            }
            return;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create asset parent");
        try (InputStream input = assets.open(assetPath); FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        }
    }

    private static String readSmallText(File file) throws IOException {
        if (file.length() > 128) throw new IOException("version marker too large");
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[128];
            int count;
            while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
            return bytes.toString("UTF-8").trim();
        }
    }

    private static String readBoundedLine(InputStream input, int maxBytes) throws IOException {
        byte[] line = readBoundedBytes(input, maxBytes);
        if (line == null) return null;
        return new String(line, StandardCharsets.UTF_8);
    }

    /** Reads through LF, rejecting oversized lines before allocating unbounded memory. */
    private static byte[] readBoundedBytes(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.min(maxBytes, 1024));
        while (true) {
            int value = input.read();
            if (value == -1) return bytes.size() == 0 ? null : bytes.toByteArray();
            if (value == '\n') {
                byte[] line = bytes.toByteArray();
                if (line.length > 0 && line[line.length - 1] == '\r') {
                    byte[] trimmed = new byte[line.length - 1];
                    System.arraycopy(line, 0, trimmed, 0, trimmed.length);
                    return trimmed;
                }
                return line;
            }
            if (bytes.size() >= maxBytes) throw new IOException("line too long");
            bytes.write(value);
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }

    private void reportError(String code) {
        if (errorDelivered.compareAndSet(false, true)) mainHandler.post(() -> listener.onError(code));
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) try { socket.close(); } catch (IOException ignored) { }
    }

    private static void closeQuietly(ServerSocket socket) {
        if (socket != null) try { socket.close(); } catch (IOException ignored) { }
    }

    private native int nativeStart(String[] arguments, String workingDirectory);
}
