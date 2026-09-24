package com.smartcattle.core_service.domain.platform.farm;

public class PlatformFarmNotFoundException extends RuntimeException {
    public PlatformFarmNotFoundException() {
        super("Farm not found");
    }
}
