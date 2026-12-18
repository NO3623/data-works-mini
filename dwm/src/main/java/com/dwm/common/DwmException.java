package com.dwm.common;

public class DwmException extends RuntimeException {

    private final ErrorCode errorCode;
    private final Object data;

    public DwmException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage(), null, null);
    }

    public DwmException(ErrorCode errorCode, String message) {
        this(errorCode, message, null, null);
    }

    public DwmException(ErrorCode errorCode, String message, Throwable cause) {
        this(errorCode, message, cause, null);
    }

    public DwmException(ErrorCode errorCode, String message, Object data) {
        this(errorCode, message, null, data);
    }

    public DwmException(ErrorCode errorCode, String message, Throwable cause, Object data) {
        super(message, cause);
        this.errorCode = errorCode;
        this.data = data;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public Object getData() {
        return data;
    }
}
