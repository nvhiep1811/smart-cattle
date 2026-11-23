package com.smartcattle.core_service.domain.business_tool.spi;

import java.net.URI;
import java.time.Duration;

/** Optional co-hosted identity boundary: it can constrain, never extend, a human approval session. */
public interface HumanApprovalSessionConstraint {
    Duration maximumTtl();
    URI requiredOrigin();
}
