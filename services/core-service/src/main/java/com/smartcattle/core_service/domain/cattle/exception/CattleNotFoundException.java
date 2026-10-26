package com.smartcattle.core_service.domain.cattle.exception;

public class CattleNotFoundException extends RuntimeException {
    public CattleNotFoundException() { super("Resource not found in selected farm"); }
}
