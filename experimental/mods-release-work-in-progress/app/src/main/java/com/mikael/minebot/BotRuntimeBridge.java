package com.mikael.minebot;

import android.content.Context;

/**
 * Narrow, AndroidNodeRuntime-independent contract between BotRuntimeService and the bot engine.
 * Implementations must be registered with BotRuntimeService.installRuntimeBridgeFactory() before
 * the first bot command is handled. No engine classes or guessed engine APIs are required here.
 *
 * <p>All methods must return promptly: connection and shutdown work belongs on the runtime's own
 * workers. start() must return a handle for an accepted session; failures before acceptance are
 * thrown. stop() must cancel pending automatic retries and begin shutdown, and the bridge must
 * emit RUNTIME_STOPPED only after the session really has stopped. Never report inferred states.
 */
public interface BotRuntimeBridge {
    RuntimeHandle start(BotSpec bot, EventListener listener) throws Exception;

    /**
     * True while this bridge owns a process-wide runtime that cannot safely be terminated or
     * restarted independently of its Android process. The service must remain foreground while
     * this is true, even when no bot session is currently active.
     */
    default boolean requiresForegroundOwnership() { return false; }

    /** Notifies the service when process-wide runtime ownership ends; callbacks may be off-main. */
    default void setRuntimeOwnershipListener(Runnable listener) { }

    /**
     * The start command may have reached the engine, but its acceptance response was lost or
     * ambiguous. The attached handle remains managed until a confirmed terminal event.
     */
    final class StartPendingException extends Exception {
        private final RuntimeHandle handle;

        public StartPendingException(String message, RuntimeHandle handle, Throwable cause) {
            super(message, cause);
            if (handle == null) throw new IllegalArgumentException("handle não pode ser nulo");
            this.handle = handle;
        }

        public RuntimeHandle getHandle() { return handle; }
    }

    interface Factory {
        /** Create one bridge for the service process. This must be quick and non-blocking. */
        BotRuntimeBridge create(Context applicationContext) throws Exception;
    }

    interface RuntimeHandle {
        /** Idempotently request shutdown and cancel retry/reconnect work; does not block. */
        void stop() throws Exception;
    }

    interface EventListener {
        /** Runtime-originated event, such as RUNTIME_CONNECTED or RUNTIME_STOPPED. */
        void onEvent(String event, String state, String message);
    }

    /** Immutable input. autoReconnect is a policy input, not a promise that retry succeeded. */
    final class BotSpec {
        public final String profileId;
        public final String name;
        public final String host;
        public final int port;
        public final String version;
        /** Exactly JAVA or BEDROCK. */
        public final String edition;
        public final boolean autoReconnect;

        public BotSpec(String profileId, String name, String host, int port, String version,
                       String edition, boolean autoReconnect) {
            this.profileId = profileId;
            this.name = name;
            this.host = host;
            this.port = port;
            this.version = version;
            this.edition = edition;
            this.autoReconnect = autoReconnect;
        }
    }
}
