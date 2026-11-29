package com.smartcattle.core_service.domain.mcp.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.TargetResource;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.UUID;

public final class McpProposalDtos {
    private McpProposalDtos() { }
    /** External preview contains only target/action identity; free-text and personnel IDs remain human-only. */
    public record Response(UUID proposalId, String toolName, String status, String executionStatus,
                           String approvalUrl, Instant expiresAt, boolean executed, TargetResource preview, ExecutionResult result,
                           String approvalMode, boolean reportedActualNotPhysicallyVerified) {
        public Response(UUID proposalId, String toolName, String status, String executionStatus,
                String approvalUrl, Instant expiresAt, boolean executed, TargetResource preview, ExecutionResult result) {
            this(proposalId, toolName, status, executionStatus, approvalUrl, expiresAt, executed, preview, result, "SELF", false);
        }
        @JsonProperty("lifecycleStatus")
        public String lifecycleStatus() {
            if ("SUCCEEDED".equals(executionStatus)) return "EXECUTED";
            if ("EXPIRED".equals(executionStatus)) return "EXPIRED";
            if ("CONFIRMED_PENDING_EXECUTION".equals(status)) return "AWAITING_EXECUTION";
            return status;
        }
    }
    public record Page(Response proposal, UUID creatorId, UUID farmId, String clientId,
                       Map<String, Object> changes, boolean canApprove, boolean canReject,
                       String title, String deadline, String farmName, boolean feedUnitReviewRequired,
                       List<PreviewRow> previewRows) { }

    public record PreviewRow(String label, String value) { }
}
