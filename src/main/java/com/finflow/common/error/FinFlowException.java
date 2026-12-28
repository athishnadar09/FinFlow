package com.finflow.common.error;

/**
 * Base unchecked exception for all FinFlow domain/business errors.
 * Extending {@link RuntimeException} allows Spring's {@code @Transactional} to roll back automatically.
 */
public class FinFlowException extends RuntimeException {

    private final ErrorCode errorCode;

    public FinFlowException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public FinFlowException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
