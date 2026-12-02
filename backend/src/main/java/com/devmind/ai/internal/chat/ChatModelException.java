package com.devmind.ai.internal.chat;

import java.io.Serial;

/**
 * A chat call failed before producing a usable response. The message never contains prompt or response content
 * (OBS-3).
 */
public class ChatModelException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Kind kind;
    private final boolean retryable;

    /** What went wrong. */
    public enum Kind {
        /** No response within the attempt's timeout. */
        TIMEOUT,
        /** Connection failure, HTTP error or unreadable response. */
        ERROR
    }

    /**
     * @param kind timeout or error
     * @param retryable whether one retry may help: connect errors, timeouts and 5xx, never 4xx (ERR-3)
     * @param message what failed, without content
     */
    public ChatModelException(Kind kind, boolean retryable, String message) {
        super(message);
        this.kind = kind;
        this.retryable = retryable;
    }

    public Kind kind() {
        return kind;
    }

    public boolean retryable() {
        return retryable;
    }
}
