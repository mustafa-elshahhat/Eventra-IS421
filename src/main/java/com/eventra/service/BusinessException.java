package com.eventra.service;

/** Expected, user-correctable failures. Persistence errors retain their original type. */
public final class BusinessException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public enum Code {
        INVALID_INPUT, NOT_FOUND, DUPLICATE, CAPACITY, SCHEDULE_CONFLICT,
        STALE_EDIT, INVALID_STATE, DELETE_RESTRICTED, CONFIRMATION_REQUIRED
    }

    private final Code code;

    BusinessException(Code code, String message) {
        super(message);
        this.code = code;
    }

    BusinessException(IllegalArgumentException cause) {
        super(cause.getMessage(), cause);
        code = Code.INVALID_INPUT;
    }

    public Code getCode() {
        return code;
    }
}
