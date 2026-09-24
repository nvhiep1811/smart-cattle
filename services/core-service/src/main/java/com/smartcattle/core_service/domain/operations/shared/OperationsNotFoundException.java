package com.smartcattle.core_service.domain.operations.shared;
public class OperationsNotFoundException extends RuntimeException {
    public OperationsNotFoundException() {super("Operations resource not found");}
}
