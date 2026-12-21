package com.esaudit.util;

/**
 * Expected, diagnosed failure such as invalid configuration or an inconsistent path. The
 * {@code Main} class prints its message without a stack trace. Other exceptions indicate an
 * unexpected failure and include a stack trace.
 */
public class EsAuditException extends Exception {

    public EsAuditException(String message) {
        super(message);
    }

    public EsAuditException(String message, Throwable cause) {
        super(message, cause);
    }
}
