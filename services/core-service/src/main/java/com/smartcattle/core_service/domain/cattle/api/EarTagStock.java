package com.smartcattle.core_service.domain.cattle.api;

import java.util.List;
import java.util.UUID;

/** The ear-tag stock, for an intake: tags it hands out must be free; tags cows arrive with must be new to the farm. */
public interface EarTagStock {
    /** Which of these codes are not free tags of the farm. */
    List<String> notFree(UUID farm, List<String> codes);

    /** Which of these codes the farm already knows, as a tag of its stock or a cow of its herd (also one gone). */
    List<String> known(UUID farm, List<String> codes);
}
