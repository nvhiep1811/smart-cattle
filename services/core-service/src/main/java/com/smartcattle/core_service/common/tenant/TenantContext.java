package com.smartcattle.core_service.common.tenant;

import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;
import java.util.UUID;

/** Selected and verified membership only; never populated directly from a client header. */
@Component @RequestScope
public class TenantContext {
    private UUID farmId;
    private UUID membershipId;
    private FarmRole role;
    public void select(UUID farmId, UUID membershipId, FarmRole role) {
        this.farmId = farmId;
        this.membershipId = membershipId;
        this.role = role;
    }
    public UUID getFarmId() { return farmId; }
    public UUID getMembershipId() { return membershipId; }
    public FarmRole getRole() { return role; }
}
