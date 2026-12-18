package com.dwm.execution;

import com.dwm.common.ErrorCode;

public class HiveExecutionException extends RuntimeException {

    private final ErrorCode errorCode;
    private final boolean retryable;
    private final boolean timeout;

    public HiveExecutionException(ErrorCode errorCode, String message, boolean retryable, boolean timeout) {
        this(errorCode, message, retryable, timeout, null);
    }

    public HiveExecutionException(ErrorCode errorCode, String message,
                                  boolean retryable, boolean timeout, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.retryable = retryable;
        this.timeout = timeout;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public boolean isTimeout() {
        return timeout;
    }
}
