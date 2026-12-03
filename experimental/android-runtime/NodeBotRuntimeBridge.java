package com.mikael.minebot;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Adapts the JSONL engine protocol to the service's per-profile runtime contract. */
public final class NodeBotRuntimeBridge implements BotRuntimeBridge {
    private static final long START_TIMEOUT_SECONDS = 120;
    private static final Set<String> ENGINE_EVENTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "starting", "connected", "logged_in", "spawned", "health", "kicked",
            "disconnected", "error", "reconnecting", "stopping", "stopped",
            "authentication_required")));
    private static NodeBotRuntimeBridge processInstance;

    /** One process-wide instance is required: nodejs-mobile cannot be restarted in-process. */
    public static synchronized NodeBotRuntimeBridge getInstance(Context context) {
        if (processInstance == null) processInstance = new NodeBotRuntimeBridge(context);
        return processInstance;
    }

    private final Context appContext;
    private volatile AndroidNodeRuntime runtime;
    private final ExecutorService writes = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "MineBot-node-bridge-writes");
        thread.setDaemon(true);
        return thread;
    });
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<JSONObject>> responses = new ConcurrentHashMap<>();
    private final AtomicLong requestIds = new AtomicLong();
    private final Object lifecycleLock = new Object();
    private volatile boolean runtimeStarted;
    private volatile boolean runtimeDead;
    private volatile String runtimeFailure;

    private NodeBotRuntimeBridge(Context context) {
        if (context == null) throw new IllegalArgumentException("context não pode ser nulo");
        appContext = context.getApplicationContext();
    }

    @Override public RuntimeHandle start(BotSpec bot, EventListener listener) throws Exception {
        if (bot == null || listener == null) throw new IllegalArgumentException("Bot e listener são obrigatórios");
        if (!"JAVA".equals(bot.edition)) {
            throw new IllegalArgumentException("BEDROCK_UNAVAILABLE: o engine Android só configura Mineflayer Java");
        }

        String engineId;
        Session session;
        do {
            engineId = "b-" + UUID.randomUUID().toString();
            session = new Session(engineId, listener);
        } while (sessions.putIfAbsent(engineId, session) != null);
        boolean commandSent = false;
        CompletableFuture<JSONObject> startResponse = null;
        try {
            ensureRuntimeStarted();
            await(ready, START_TIMEOUT_SECONDS, "NODE_READY_TIMEOUT");
            if (runtimeDead) throw new IllegalStateException("NODE_RUNTIME_UNAVAILABLE");

            JSONObject command = new JSONObject();
            command.put("command", "start");
            command.put("id", nextRequestId());
            command.put("botId", engineId);
            command.put("edition", "java");
            command.put("host", bot.host);
            command.put("port", bot.port);
            command.put("version", bot.version);
            command.put("auth", new JSONObject().put("type", "offline").put("username", bot.name));
            command.put("reconnect", bot.autoReconnect);

            startResponse = request(command);
            commandSent = true;
            JSONObject envelope = await(startResponse, START_TIMEOUT_SECONDS, "ENGINE_START_TIMEOUT");
            if (!envelope.optBoolean("ok", false)) {
                JSONObject error = envelope.optJSONObject("error");
                if (isPreAcceptanceError(error)) commandSent = false;
                throw engineRejection(error);
            }
            JSONObject result = envelope.optJSONObject("result");
            String acceptedState = result == null ? "" : result.optString("state", "");
            if (result == null || !engineId.equals(result.optString("botId", null))
                    || !isKnownState(acceptedState) || "stopped".equals(acceptedState)
                    || session.terminal.get()) {
                throw new IllegalStateException("ENGINE_START_PROTOCOL_ERROR");
            }
            session.accepted.set(true);
            if (session.stopRequested.get()) enqueueStop(session);
            return session;
        } catch (Exception failure) {
            if (startResponse != null) cancelPending(startResponse);
            if (commandSent) {
                // A timed-out start or START_FAILED may have created a retrying engine session.
                // Queue stop after start and detach the failed service listener.
                session.discardAfterCleanup.set(true);
                session.listener = null;
                enqueueStop(session);
            } else {
                sessions.remove(engineId, session);
            }
            throw failure;
        }
    }

    private void ensureRuntimeStarted() throws Exception {
        synchronized (lifecycleLock) {
            if (runtimeDead) throw new IllegalStateException("NODE_RUNTIME_UNAVAILABLE");
            if (runtimeStarted) return;
            runtimeStarted = true;
            try {
                runtime = new AndroidNodeRuntime(appContext, new AndroidNodeRuntime.Listener() {
                    @Override public void onReady() {
                        if (!runtimeDead) ready.complete(null);
                    }

                    @Override public void onMessage(String jsonLine) { handleMessage(jsonLine); }

                    @Override public void onError(String code) { failRuntime(code); }

                    @Override public void onStopped(int exitCode) {
                        failRuntime("NODE_STOPPED_" + exitCode);
                    }
                });
                runtime.start();
            } catch (RuntimeException | LinkageError failure) {
                failRuntime("NODE_START_FAILED");
                throw new IllegalStateException("NODE_START_FAILED", failure);
            }
        }
    }

    private String nextRequestId() { return "bridge-" + requestIds.incrementAndGet(); }

    private CompletableFuture<JSONObject> request(JSONObject command) {
        String id = command.optString("id", null);
        if (id == null || id.isEmpty()) return failedFuture(new IllegalArgumentException("Missing request id"));
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        responses.put(id, result);
        try {
            writes.execute(() -> {
                if (runtimeDead || !runtime.send(command.toString())) {
                    CompletableFuture<JSONObject> pending = responses.remove(id);
                    if (pending != null) pending.completeExceptionally(
                            new IllegalStateException(runtimeFailure == null ? "NODE_SEND_FAILED" : runtimeFailure));
                }
            });
        } catch (RejectedExecutionException rejected) {
            responses.remove(id, result);
            result.completeExceptionally(new IllegalStateException("NODE_BRIDGE_CLOSED", rejected));
        }
        return result;
    }

    private void handleMessage(String jsonLine) {
        final JSONObject message;
        try {
            message = new JSONObject(jsonLine);
        } catch (JSONException malformed) {
            failRuntime("NODE_PROTOCOL_ERROR");
            return;
        }
        String type = message.optString("type", "");
        if ("response".equals(type)) {
            String id = message.optString("id", "");
            CompletableFuture<JSONObject> response = responses.remove(id);
            if (response != null) response.complete(message);
            return;
        }
        if ("event".equals(type)) {
            handleEngineEvent(message);
            return;
        }
        if ("fatal".equals(type)) {
            failRuntime("NODE_ENGINE_FATAL");
        }
    }

    private void handleEngineEvent(JSONObject message) {
        String engineId = message.optString("botId", "");
        String event = message.optString("event", "");
        if (!ENGINE_EVENTS.contains(event)) return;
        Session session = sessions.get(engineId);
        if (session == null || session.terminal.get()) return;
        String state = message.optString("state", "");
        if (state.isEmpty() || state.length() > 64) state = null;
        String text = message.optString("message", "");
        if (text.length() > 500) text = text.substring(0, 500);
        String code = "RUNTIME_" + event.toUpperCase(Locale.US);
        if ("stopped".equals(event)) {
            if (!"stopped".equals(state)) return;
            if (!session.terminal.compareAndSet(false, true)) return;
            sessions.remove(engineId, session);
        }
        notifyListener(session, code, state, text.isEmpty() ? null : text);
    }

    private void failRuntime(String code) {
        synchronized (lifecycleLock) {
            if (runtimeDead) return;
            runtimeDead = true;
            runtimeFailure = code == null ? "NODE_RUNTIME_FAILED" : code;
        }
        ready.completeExceptionally(new IllegalStateException(runtimeFailure));
        IllegalStateException failure = new IllegalStateException(runtimeFailure);
        for (Map.Entry<String, CompletableFuture<JSONObject>> entry : responses.entrySet()) {
            if (responses.remove(entry.getKey(), entry.getValue())) entry.getValue().completeExceptionally(failure);
        }
        // Node exit is not proof that each Mineflayer client emitted a terminal event. Keep
        // sessions managed and report only the confirmed loss of the shared engine process.
        for (Session session : sessions.values()) {
            if (!session.terminal.get()) notifyListener(session, "RUNTIME_ENGINE_UNAVAILABLE", null, runtimeFailure);
        }
    }

    private void enqueueStop(Session session) {
        if (session.terminal.get() || !session.stopQueued.compareAndSet(false, true)) return;
        if (runtimeDead) {
            session.stopQueued.set(false);
            notifyListener(session, "RUNTIME_STOP_FAILED", null,
                    "O engine não está disponível para confirmar a parada.");
            return;
        }
        try {
            JSONObject command = new JSONObject();
            command.put("command", "stop");
            command.put("id", nextRequestId());
            command.put("botId", session.engineId);
            request(command).whenComplete((response, failure) -> {
                if (failure != null) {
                    session.stopQueued.set(false);
                    if (!session.terminal.get()) notifyListener(session, "RUNTIME_STOP_FAILED", null,
                            "O engine não confirmou o pedido de parada.");
                    return;
                }
                if (!response.optBoolean("ok", false)) {
                    session.stopQueued.set(false);
                    JSONObject error = response.optJSONObject("error");
                    if (session.discardAfterCleanup.get() && error != null
                            && "BOT_NOT_FOUND".equals(error.optString("code", ""))) {
                        discardFailedStart(session);
                        return;
                    }
                    if (!session.terminal.get()) notifyListener(session, "RUNTIME_STOP_FAILED", null,
                            "O engine recusou o pedido de parada.");
                    return;
                }
                JSONObject result = response.optJSONObject("result");
                if (result == null || !session.engineId.equals(result.optString("botId", null))) {
                    session.stopQueued.set(false);
                    notifyListener(session, "RUNTIME_STOP_FAILED", null,
                            "Resposta de parada inválida; o estado do bot permanece desconhecido.");
                    return;
                }
                boolean stopped = result.optBoolean("stopped", false);
                String state = result.optString("state", null);
                if (stopped && !"stopped".equals(state)) {
                    session.stopQueued.set(false);
                    notifyListener(session, "RUNTIME_STOP_FAILED", state,
                            "Resposta de parada sem estado terminal confirmado.");
                    return;
                }
                if (!stopped && !session.terminal.get()) {
                    session.stopQueued.set(false);
                    if (session.discardAfterCleanup.get()) {
                        // Engine reports the failed start has no active client or retry to stop.
                        discardFailedStart(session);
                        return;
                    }
                    notifyListener(session, "RUNTIME_STOP_UNCONFIRMED", state,
                            "O engine ainda não confirmou a parada do bot.");
                }
            });
        } catch (JSONException failure) {
            session.stopQueued.set(false);
            notifyListener(session, "RUNTIME_STOP_FAILED", null,
                    "Não foi possível montar o pedido de parada.");
        }
    }

    private static RuntimeException engineRejection(JSONObject error) {
        String code = error == null ? "UNKNOWN" : error.optString("code", "UNKNOWN");
        if (code.length() > 32 || !code.matches("[A-Za-z0-9_-]+")) code = "UNKNOWN";
        // Engine error text is intentionally not forwarded across this boundary.
        return new IllegalStateException("ENGINE_REJECTED_" + code);
    }

    private static boolean isPreAcceptanceError(JSONObject error) {
        if (error == null) return false;
        String code = error.optString("code", "");
        // These engine errors are raised before a bot is inserted into its session map.
        return "INVALID_REQUEST".equals(code) || "CREDENTIALS_FORBIDDEN".equals(code)
                || "INVALID_ARGUMENT".equals(code) || "SHUTTING_DOWN".equals(code)
                || "BEDROCK_UNAVAILABLE".equals(code) || "DUPLICATE_BOT".equals(code)
                || "UNKNOWN_COMMAND".equals(code);
    }

    private void cancelPending(CompletableFuture<JSONObject> pending) {
        for (Map.Entry<String, CompletableFuture<JSONObject>> entry : responses.entrySet()) {
            if (entry.getValue() == pending && responses.remove(entry.getKey(), pending)) {
                pending.completeExceptionally(new IllegalStateException("ENGINE_REQUEST_ABANDONED"));
                return;
            }
        }
    }

    private static void notifyListener(Session session, String event, String state, String message) {
        EventListener listener = session.listener;
        if (listener == null) return;
        try {
            listener.onEvent(event, state, message);
        } catch (RuntimeException ignored) {
            // Runtime callbacks must not terminate the shared Node process reader.
        }
    }

    private void discardFailedStart(Session session) {
        if (session.discardAfterCleanup.get()) {
            session.terminal.set(true);
            sessions.remove(session.engineId, session);
        }
    }

    private static boolean isKnownState(String state) {
        return "connecting".equals(state) || "connected".equals(state)
                || "spawned".equals(state) || "stopping".equals(state)
                || "disconnected".equals(state) || "error".equals(state) || "stopped".equals(state);
    }

    private static <T> T await(CompletableFuture<T> future, long timeoutSeconds, String timeoutCode)
            throws Exception {
        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            throw new IllegalStateException(timeoutCode, timeout);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IllegalStateException("NODE_RUNTIME_FAILED", cause);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        }
    }

    private static <T> CompletableFuture<T> failedFuture(Throwable failure) {
        CompletableFuture<T> future = new CompletableFuture<>();
        future.completeExceptionally(failure);
        return future;
    }

    private final class Session implements RuntimeHandle {
        final String engineId;
        volatile EventListener listener;
        final AtomicBoolean accepted = new AtomicBoolean(false);
        final AtomicBoolean stopRequested = new AtomicBoolean(false);
        final AtomicBoolean stopQueued = new AtomicBoolean(false);
        final AtomicBoolean terminal = new AtomicBoolean(false);
        final AtomicBoolean discardAfterCleanup = new AtomicBoolean(false);

        Session(String engineId, EventListener listener) {
            this.engineId = engineId;
            this.listener = listener;
        }

        @Override public void stop() {
            if (terminal.get()) return;
            stopRequested.set(true);
            if (accepted.get()) enqueueStop(this);
        }
    }
}
