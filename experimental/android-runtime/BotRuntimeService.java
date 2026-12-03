package com.mikael.minebot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * User-visible foreground owner of bot sessions. Android service commands and runtime callbacks
 * are serialized on the main looper; potentially blocking engine calls run on one worker.
 *
 * <p>The service defaults to {@link NodeBotRuntimeBridge}, which adapts the JSONL engine protocol
 * to {@link BotRuntimeBridge}. An explicitly installed factory may replace that default. Runtime
 * lifecycle events are forwarded only when confirmed by the engine; a missing/failed runtime never
 * causes the service to claim that a bot started.
 *
 * <p>Special-use foreground service has no short dataSync timeout. Stop requests remain pending
 * until the engine confirms RUNTIME_STOPPED; the bridge's stop contract must cancel reconnects.
 * Android 12+ foreground-service start restrictions still apply: start from a user-visible flow.
 */
public final class BotRuntimeService extends Service {
    public static final String ACTION_START = "com.mikael.minebot.action.START_RUNTIME_HOST";
    public static final String ACTION_STOP_ALL = "com.mikael.minebot.action.STOP_RUNTIME_HOST";
    public static final String ACTION_START_BOT = "com.mikael.minebot.action.START_BOT";
    public static final String ACTION_STOP_BOT = "com.mikael.minebot.action.STOP_BOT";
    public static final String ACTION_RUNTIME_EVENT = "com.mikael.minebot.action.RUNTIME_EVENT";

    public static final String EXTRA_PROFILE_ID = "profileId";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_VERSION = "version";
    public static final String EXTRA_EDITION = "edition";
    public static final String EXTRA_AUTO_RECONNECT = "reconnect";
    public static final String EXTRA_EVENT = "event";
    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_EVENT_JSON = "eventJson";

    private static final String CHANNEL_ID = "bot_runtime";
    private static final int NOTIFICATION_ID = 4101;
    private static final int MAX_EVENT_TEXT = 500;
    private static volatile BotRuntimeBridge.Factory bridgeFactory;

    /**
     * Install the engine adapter once per app process, before sending bot commands. Calling this
     * twice with a different factory is rejected so an active service cannot silently switch
     * engines. Call from the eventual Application/adapter integration point, not an Activity view.
     */
    public static synchronized void installRuntimeBridgeFactory(BotRuntimeBridge.Factory factory) {
        if (factory == null) throw new IllegalArgumentException("factory não pode ser nula");
        if (bridgeFactory != null && bridgeFactory != factory) {
            throw new IllegalStateException("A factory do runtime já foi instalada");
        }
        bridgeFactory = factory;
    }

    /** Legacy host-only start; it does not represent a running bot. */
    public static void start(Context context) {
        Context app = contextOf(context);
        dispatch(app, new Intent(app, BotRuntimeService.class).setAction(ACTION_START));
    }

    /** Starts one bot using the saved profile values; reconnect policy is passed unchanged. */
    public static void startBot(Context context, String profileId, String name, String host,
                                int port, String version, String edition, boolean autoReconnect) {
        Intent intent = new Intent(contextOf(context), BotRuntimeService.class)
                .setAction(ACTION_START_BOT)
                .putExtra(EXTRA_PROFILE_ID, profileId)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_HOST, host)
                .putExtra(EXTRA_PORT, port)
                .putExtra(EXTRA_VERSION, version)
                .putExtra(EXTRA_EDITION, edition)
                .putExtra(EXTRA_AUTO_RECONNECT, autoReconnect);
        dispatch(contextOf(context), intent);
    }

    /** Requests graceful shutdown of every managed bot; it does not abruptly stop the service. */
    public static void stop(Context context) {
        Context app = contextOf(context);
        dispatch(app, new Intent(app, BotRuntimeService.class).setAction(ACTION_STOP_ALL));
    }

    /** Requests graceful shutdown for a profile ID. */
    public static void stopBot(Context context, String profileId) {
        Context app = contextOf(context);
        dispatch(app, new Intent(app, BotRuntimeService.class).setAction(ACTION_STOP_BOT)
                .putExtra(EXTRA_PROFILE_ID, profileId));
    }

    private static Context contextOf(Context context) {
        if (context == null) throw new IllegalArgumentException("context não pode ser nulo");
        return context.getApplicationContext();
    }

    private static void dispatch(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent);
        else context.startService(intent);
    }

    private static final class BotRun {
        final BotRuntimeBridge.BotSpec spec;
        final String runId = UUID.randomUUID().toString();
        BotRuntimeBridge.RuntimeHandle handle;
        boolean stopRequested;

        BotRun(BotRuntimeBridge.BotSpec spec) { this.spec = spec; }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, BotRun> runs = new HashMap<>(); // main-looper confined
    private ExecutorService engineCalls;
    private BotRuntimeBridge bridge; // main-looper confined; one bridge for this service process
    private boolean shuttingDown;
    private boolean hostRequested;
    private int latestStartId;

    @Override public void onCreate() {
        super.onCreate();
        engineCalls = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "MineBot-runtime-control");
            thread.setDaemon(false);
            return thread;
        });
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        latestStartId = startId;
        String action = intent == null ? null : intent.getAction();
        try {
            // Also promote stop commands: stop(Context) may be the call that creates this service
            // on Android O+, and startForegroundService must be followed by startForeground.
            promoteToForeground();
        } catch (RuntimeException failure) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }

        if (ACTION_START.equals(action)) {
            hostRequested = true;
            shuttingDown = false;
            updateNotification();
        } else if (ACTION_START_BOT.equals(action)) {
            if (shuttingDown) {
                emitServiceEvent("SERVICE_SHUTTING_DOWN", null, null, null, "Service is stopping");
            } else {
                acceptStart(intent);
            }
        } else if (ACTION_STOP_BOT.equals(action)) {
            requestStop(intent == null ? null : intent.getStringExtra(EXTRA_PROFILE_ID));
        } else if (ACTION_STOP_ALL.equals(action)) {
            hostRequested = false;
            shuttingDown = true;
            requestStopAll();
        } else {
            emitServiceEvent("SERVICE_COMMAND_REJECTED", null, null, null, "Unknown service action");
            stopIfIdle();
        }
        return START_NOT_STICKY;
    }

    private void acceptStart(Intent intent) {
        BotRuntimeBridge.BotSpec spec = readAndValidateSpec(intent);
        if (spec == null) {
            emitServiceEvent("SERVICE_COMMAND_REJECTED", null, null, null, "Invalid bot profile data");
            stopIfIdle();
            return;
        }
        BotRun existing = runs.get(spec.profileId);
        if (existing != null) {
            emitServiceEvent("SERVICE_DUPLICATE_START", spec.profileId, existing.runId, null,
                    "A session for this profile is already managed");
            updateNotification();
            return;
        }

        BotRuntimeBridge runtime = resolveBridge(spec.profileId);
        if (runtime == null) {
            updateNotification();
            stopIfIdle();
            return;
        }

        BotRun run = new BotRun(spec);
        runs.put(spec.profileId, run);
        updateNotification();
        engineCalls.execute(() -> {
            BotRuntimeBridge.RuntimeHandle handle;
            try {
                handle = runtime.start(spec, (event, state, message) -> {
                    // Runtime may callback from any thread, including synchronously in start().
                    mainHandler.post(() -> onRuntimeEvent(run, event, state, message));
                });
                if (handle == null) throw new IllegalStateException("Runtime returned no session handle");
            } catch (Exception failure) {
                mainHandler.post(() -> onStartFailed(run, safeMessage(failure)));
                return;
            }
            mainHandler.post(() -> onHandleReady(run, handle));
        });
    }

    private BotRuntimeBridge resolveBridge(String profileId) {
        if (bridge != null) return bridge;
        BotRuntimeBridge.Factory factory = bridgeFactory;
        if (factory == null) factory = NodeBotRuntimeBridge::getInstance;
        try {
            BotRuntimeBridge created = factory.create(getApplicationContext());
            if (created == null) throw new IllegalStateException("Bridge factory returned null");
            bridge = created;
            return created;
        } catch (Exception failure) {
            emitServiceEvent("SERVICE_RUNTIME_UNAVAILABLE", profileId, null, null, safeMessage(failure));
            return null;
        }
    }

    private void onHandleReady(BotRun run, BotRuntimeBridge.RuntimeHandle handle) {
        if (runs.get(run.spec.profileId) != run) {
            // A terminal callback may have arrived before start() returned. Do not leak a late handle.
            invokeStop(handle, run);
            return;
        }
        run.handle = handle;
        if (run.stopRequested || shuttingDown) requestStop(run.spec.profileId);
        updateNotification();
    }

    private void onStartFailed(BotRun run, String message) {
        if (runs.get(run.spec.profileId) != run) return;
        runs.remove(run.spec.profileId);
        emitServiceEvent("SERVICE_RUNTIME_START_FAILED", run.spec.profileId, run.runId, null, message);
        updateNotification();
        stopIfIdle();
    }

    private void onRuntimeEvent(BotRun run, String event, String state, String message) {
        // Ignore callbacks from an old generation after a profile has been stopped/restarted.
        if (runs.get(run.spec.profileId) != run) return;
        if (!isRuntimeEvent(event)) {
            emitServiceEvent("SERVICE_BRIDGE_PROTOCOL_ERROR", run.spec.profileId, run.runId, null,
                    "Bridge emitted an invalid event code");
            return;
        }
        emit(event, run.spec, run.runId, state, message);
        if ("RUNTIME_STOPPED".equals(event) && runs.get(run.spec.profileId) == run) {
            runs.remove(run.spec.profileId);
            updateNotification();
            stopIfIdle();
        }
    }

    private void requestStop(String profileId) {
        if (profileId == null || profileId.trim().isEmpty()) {
            emitServiceEvent("SERVICE_COMMAND_REJECTED", null, null, null, "Missing profileId");
            stopIfIdle();
            return;
        }
        BotRun run = runs.get(profileId);
        if (run == null) {
            emitServiceEvent("SERVICE_BOT_NOT_RUNNING", profileId, null, null,
                    "No managed session exists for this profile");
            stopIfIdle();
            return;
        }
        run.stopRequested = true;
        if (run.handle != null) invokeStop(run.handle, run);
        updateNotification();
    }

    private void requestStopAll() {
        if (runs.isEmpty()) {
            stopIfIdle();
            return;
        }
        for (BotRun run : runs.values().toArray(new BotRun[0])) {
            run.stopRequested = true;
            if (run.handle != null) invokeStop(run.handle, run);
        }
        updateNotification();
    }

    private void invokeStop(BotRuntimeBridge.RuntimeHandle handle, BotRun run) {
        Runnable stopCall = () -> {
            try {
                handle.stop(); // adapter contract: cancels retries and returns promptly
            } catch (Exception failure) {
                mainHandler.post(() -> emitServiceEvent("SERVICE_RUNTIME_STOP_FAILED",
                        run.spec.profileId, run.runId, null, safeMessage(failure)));
            }
        };
        try {
            engineCalls.execute(stopCall);
        } catch (RejectedExecutionException serviceAlreadyDestroyed) {
            // Destruction already triggered best-effort stop; a late handle still gets one final
            // idempotent stop request rather than crashing the main looper.
            stopCall.run();
        }
    }

    private BotRuntimeBridge.BotSpec readAndValidateSpec(Intent intent) {
        if (intent == null) return null;
        String profileId = intent.getStringExtra(EXTRA_PROFILE_ID);
        String name = intent.getStringExtra(EXTRA_NAME);
        String host = intent.getStringExtra(EXTRA_HOST);
        int port = intent.getIntExtra(EXTRA_PORT, -1);
        String version = intent.getStringExtra(EXTRA_VERSION);
        String edition = intent.getStringExtra(EXTRA_EDITION);
        if (!hasText(profileId, 128) || !hasText(name, 128) || !hasText(host, 253)
                || port < 1 || port > 65535 || !hasText(version, 64) || !hasText(edition, 16)) return null;
        edition = edition.toUpperCase(Locale.US);
        if (!"JAVA".equals(edition) && !"BEDROCK".equals(edition)) return null;
        return new BotRuntimeBridge.BotSpec(profileId, name, host, port, version, edition,
                intent.getBooleanExtra(EXTRA_AUTO_RECONNECT, false));
    }

    private static boolean hasText(String value, int maxLength) {
        return value != null && !value.trim().isEmpty() && value.length() <= maxLength;
    }

    private static boolean isRuntimeEvent(String event) {
        return event != null && event.startsWith("RUNTIME_") && event.length() <= 64;
    }

    private void emitServiceEvent(String event, String profileId, String runId, String state,
                                  String message) {
        emit(event, profileId, runId, state, message);
    }

    private void emit(String event, BotRuntimeBridge.BotSpec spec, String runId,
                      String state, String message) {
        emit(event, spec == null ? null : spec.profileId, runId, state, message);
    }

    private void emit(String event, String profileId, String runId, String state, String message) {
        JSONObject json = new JSONObject();
        try {
            json.put("event", event);
            json.put("time", System.currentTimeMillis());
            if (profileId != null) {
                json.put("profileId", profileId);
                json.put("botId", profileId);
            }
            if (runId != null) json.put("runId", runId);
            if (state != null && !state.isEmpty()) json.put("state", truncate(state));
            if (message != null && !message.isEmpty()) json.put("message", truncate(message));
        } catch (JSONException impossible) {
            return;
        }
        Intent broadcast = new Intent(ACTION_RUNTIME_EVENT)
                .setPackage(getPackageName())
                .putExtra(EXTRA_EVENT, event)
                .putExtra(EXTRA_EVENT_JSON, json.toString());
        if (profileId != null) broadcast.putExtra(EXTRA_PROFILE_ID, profileId);
        if (state != null) broadcast.putExtra(EXTRA_STATE, truncate(state));
        sendBroadcast(broadcast);
    }

    private static String truncate(String value) {
        return value.length() <= MAX_EVENT_TEXT ? value : value.substring(0, MAX_EVENT_TEXT);
    }

    private static String safeMessage(Exception failure) {
        String message = failure.getMessage();
        return message == null || message.trim().isEmpty()
                ? failure.getClass().getSimpleName() : truncate(message);
    }

    private void promoteToForeground() {
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification() {
        Intent stopIntent = new Intent(this, BotRuntimeService.class).setAction(ACTION_STOP_ALL);
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent stopPendingIntent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? PendingIntent.getForegroundService(this, 0, stopIntent, pendingFlags)
                : PendingIntent.getService(this, 0, stopIntent, pendingFlags);
        String content = runs.isEmpty()
                ? (hostRequested ? "Host ativo; nenhum bot reportado pelo runtime" : "Preparando serviço de bots")
                : "Gerenciando " + runs.size() + (runs.size() == 1 ? " sessão" : " sessões");
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_mine_bot)
                .setContentTitle("Mine-bot · serviço em primeiro plano")
                .setContentText(content)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,
                        "Parar bots", stopPendingIntent)
                .build();
    }

    private void updateNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "Serviço de bots", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Estado do serviço foreground que mantém sessões de bots.");
            manager.createNotificationChannel(channel);
        }
    }

    private void stopIfIdle() {
        if (!runs.isEmpty() || hostRequested) return;
        if (latestStartId > 0) stopSelfResult(latestStartId);
        else stopSelf();
    }

    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
    }

    @Override public void onDestroy() {
        // Best-effort cleanup if Android destroys the process/service outside the normal stop flow.
        for (BotRun run : runs.values()) {
            if (run.handle != null) {
                try { run.handle.stop(); } catch (Exception ignored) { /* no fabricated stop event */ }
            }
        }
        runs.clear();
        if (engineCalls != null) engineCalls.shutdown();
        stopForegroundCompat();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
