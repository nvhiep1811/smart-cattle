package com.smartcattle.core_service.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    SUCCESS("SUCCESS", "Operation completed successfully", HttpStatus.OK),
    
    // Auth & User Success
    AUTH_LOGIN_SUCCESS("AUTH_LOGIN_SUCCESS", "Login successful", HttpStatus.OK),
    USER_PROFILE_SUCCESS("USER_PROFILE_SUCCESS", "User profile retrieved successfully", HttpStatus.OK),
    REFRESH_TOKEN_SUCCESS("REFRESH_TOKEN_SUCCESS", "Access token refreshed successfully", HttpStatus.OK),
    AUTH_LOGOUT_SUCCESS("AUTH_LOGOUT_SUCCESS", "Logged out successfully", HttpStatus.OK),
    AUTH_LOGOUT_ALL_SUCCESS("AUTH_LOGOUT_ALL_SUCCESS", "Logged out from all devices successfully", HttpStatus.OK),
    SESSION_LIST_SUCCESS("SESSION_LIST_SUCCESS", "Signed-in devices retrieved successfully", HttpStatus.OK),
    SESSION_REVOKE_SUCCESS("SESSION_REVOKE_SUCCESS", "Device signed out successfully", HttpStatus.OK),
    SESSION_NOT_FOUND("SESSION_NOT_FOUND", "Session not found", HttpStatus.NOT_FOUND),
    PASSWORD_CHANGE_SUCCESS("PASSWORD_CHANGE_SUCCESS", "Password changed successfully", HttpStatus.OK),
    FORGOT_PASSWORD_SUCCESS("FORGOT_PASSWORD_SUCCESS", "Password reset request created successfully", HttpStatus.OK),
    RESET_PASSWORD_SUCCESS("RESET_PASSWORD_SUCCESS", "Password reset successfully", HttpStatus.OK),

    // Passkey Success
    PASSKEY_REGISTER_OPTIONS_SUCCESS("PASSKEY_REGISTER_OPTIONS_SUCCESS", "Passkey registration options generated", HttpStatus.OK),
    PASSKEY_REAUTH_SUCCESS("PASSKEY_REAUTH_SUCCESS", "Recent password verification completed", HttpStatus.OK),
    PASSKEY_REGISTER_SUCCESS("PASSKEY_REGISTER_SUCCESS", "Passkey registered successfully", HttpStatus.OK),
    PASSKEY_LOGIN_OPTIONS_SUCCESS("PASSKEY_LOGIN_OPTIONS_SUCCESS", "Passkey login options generated", HttpStatus.OK),
    PASSKEY_LOGIN_SUCCESS("PASSKEY_LOGIN_SUCCESS", "Passkey login successful", HttpStatus.OK),
    PASSKEY_LIST_SUCCESS("PASSKEY_LIST_SUCCESS", "User passkeys retrieved successfully", HttpStatus.OK),
    PASSKEY_DELETE_SUCCESS("PASSKEY_DELETE_SUCCESS", "Passkey deleted successfully", HttpStatus.OK),

    // Validation & Auth Errors
    INVALID_INPUT("INVALID_INPUT", "Invalid input data provided", HttpStatus.BAD_REQUEST),
    BARN_HELD_BY_OTHER_LOT("BARN_HELD_BY_OTHER_LOT", "The barn is held by another lot.", HttpStatus.CONFLICT),
    IMAGE_OUT_OF_SCOPE("IMAGE_OUT_OF_SCOPE", "Image is outside the supported cattle or cattle skin scope", HttpStatus.UNPROCESSABLE_CONTENT),
    IMAGE_SCOPE_UNCERTAIN("IMAGE_SCOPE_UNCERTAIN", "Image scope could not be confirmed; please retake the image", HttpStatus.UNPROCESSABLE_CONTENT),
    UNAUTHORIZED("UNAUTHORIZED", "Unauthorized access or session expired", HttpStatus.UNAUTHORIZED),
    FORBIDDEN("FORBIDDEN", "Access denied for this role or farm", HttpStatus.FORBIDDEN),
    FARM_REAUTHENTICATION_REQUIRED("FARM_REAUTHENTICATION_REQUIRED", "Sign in again to access this farm", HttpStatus.FORBIDDEN),
    RESOURCE_NOT_FOUND("RESOURCE_NOT_FOUND", "Resource not found", HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED("METHOD_NOT_ALLOWED", "HTTP method is not allowed for this resource", HttpStatus.METHOD_NOT_ALLOWED),
    AGENT_CONVERSATION_NOT_FOUND("AGENT_CONVERSATION_NOT_FOUND", "Agent conversation not found", HttpStatus.NOT_FOUND),
    CONFLICT("CONFLICT", "Data conflicts with an existing record", HttpStatus.CONFLICT),
    PRICE_JUMP_UNCONFIRMED("PRICE_JUMP_UNCONFIRMED", "New price differs by more than 3x from previous price; explicit confirmation is required", HttpStatus.CONFLICT),
    CARE_PLAN_NEW_METHOD_NAME_REQUIRED("CARE_PLAN_NEW_METHOD_NAME_REQUIRED",
            "This change makes the lot differ from its method: name the lot's own method", HttpStatus.CONFLICT),
    SUPPORT_TICKET_QUOTA_EXCEEDED("SUPPORT_TICKET_QUOTA_EXCEEDED", "Support ticket limit reached", HttpStatus.CONFLICT),
    FARM_LIMIT_REACHED("FARM_LIMIT_REACHED", "Farm limit reached for the owner account", HttpStatus.CONFLICT),
    FARM_OWNERSHIP_LIMIT_EXCEEDED("FARM_OWNERSHIP_LIMIT_EXCEEDED", "Farm ownership limit exceeded", HttpStatus.CONFLICT),
    WORK_TASK_TIME_CONFLICT("WORK_TASK_TIME_CONFLICT", "The assignee has overlapping planned work", HttpStatus.CONFLICT),
    KEEPER_TAKEN("KEEPER_TAKEN", "The worker already keeps another running lot", HttpStatus.CONFLICT),
    KEEPERS_CHANGED("KEEPERS_CHANGED", "The lot's keepers changed meanwhile; look again", HttpStatus.CONFLICT),
    PLAN_TASK_DAY_FIXED("PLAN_TASK_DAY_FIXED", "Work of a plan keeps its day: move it within the day, or postpone it through the plan", HttpStatus.CONFLICT),
    KEEPER_HAS_LOT("KEEPER_HAS_LOT", "The worker keeps a running lot; hand it over first", HttpStatus.CONFLICT),
    TASK_REASSIGNED("TASK_REASSIGNED", "The work was handed to another keeper", HttpStatus.CONFLICT),
    WORK_TASK_TIME_UNVERIFIED("WORK_TASK_TIME_UNVERIFIED", "Work timing needs verification or replanning", HttpStatus.CONFLICT),
    IDEMPOTENCY_REPLAY_EXPIRED("IDEMPOTENCY_REPLAY_EXPIRED", "Command replay window has expired; the command was not executed again", HttpStatus.CONFLICT),
    SYNC_CURSOR_INVALID("SYNC_CURSOR_INVALID", "Invalid synchronization cursor", HttpStatus.BAD_REQUEST),
    SYNC_SCOPE_CHANGED("SYNC_SCOPE_CHANGED", "Synchronization scope changed; bootstrap is required", HttpStatus.CONFLICT),
    SYNC_BOOTSTRAP_REQUIRED("SYNC_BOOTSTRAP_REQUIRED", "Synchronization cursor expired; bootstrap is required", HttpStatus.GONE),
    SYNC_SNAPSHOT_TOO_LARGE("SYNC_SNAPSHOT_TOO_LARGE", "Offline snapshot exceeds supported limits", HttpStatus.CONTENT_TOO_LARGE),
    NOTIFICATION_NOT_FOUND("NOTIFICATION_NOT_FOUND", "Notification not found", HttpStatus.NOT_FOUND),
    SERVICE_PLAN_NOT_FOUND("SERVICE_PLAN_NOT_FOUND", "Service plan not found", HttpStatus.NOT_FOUND),
    SUBSCRIPTION_ORDER_NOT_FOUND("SUBSCRIPTION_ORDER_NOT_FOUND", "Subscription order not found", HttpStatus.NOT_FOUND),
    SUBSCRIPTION_ORDER_ALREADY_OPEN("SUBSCRIPTION_ORDER_ALREADY_OPEN", "Farm already has an unresolved subscription order", HttpStatus.CONFLICT),
    SERVICE_PLAN_VERSION_MISMATCH("SERVICE_PLAN_VERSION_MISMATCH", "Service plan was updated; reload the price list and try again", HttpStatus.CONFLICT),
    SERVICE_PLAN_NOT_PURCHASABLE("SERVICE_PLAN_NOT_PURCHASABLE", "Service plan is not currently purchasable", HttpStatus.CONFLICT),
    SUBSCRIPTION_STATE_CHANGED("SUBSCRIPTION_STATE_CHANGED", "Farm subscription state changed; reload and try again", HttpStatus.CONFLICT),
    FEATURE_NOT_INCLUDED("FEATURE_NOT_INCLUDED", "Feature is not included in the current subscription", HttpStatus.FORBIDDEN),
    SUBSCRIPTION_LIMIT_EXCEEDED("SUBSCRIPTION_LIMIT_EXCEEDED", "Subscription capacity limit exceeded", HttpStatus.CONFLICT),
    SUBSCRIPTION_POLICY_UNAVAILABLE("SUBSCRIPTION_POLICY_UNAVAILABLE", "Subscription policy is unavailable", HttpStatus.SERVICE_UNAVAILABLE),
    SUBSCRIPTION_REQUIRED("SUBSCRIPTION_REQUIRED", "An active subscription is required", HttpStatus.FORBIDDEN),
    FREE_ALLOCATION_UNAVAILABLE("FREE_ALLOCATION_UNAVAILABLE", "The account has no unused free farm allocation", HttpStatus.CONFLICT),
    OWNER_ACCOUNT_REQUIRED("OWNER_ACCOUNT_REQUIRED", "A separately registered and verified owner account is required", HttpStatus.FORBIDDEN),
    AI_USAGE_LIMIT_EXCEEDED("AI_USAGE_LIMIT_EXCEEDED", "Monthly AI usage limit exceeded", HttpStatus.CONFLICT),
    AI_REQUEST_IN_PROGRESS("AI_REQUEST_IN_PROGRESS", "AI request is still being resolved", HttpStatus.CONFLICT),
    AI_REQUEST_EXPIRED("AI_REQUEST_EXPIRED", "AI request has expired or is no longer usable", HttpStatus.CONFLICT),
    SERVICE_UNAVAILABLE("SERVICE_UNAVAILABLE", "Service temporarily unavailable", HttpStatus.SERVICE_UNAVAILABLE),
    AI_PROVIDER_RATE_LIMITED("AI_PROVIDER_RATE_LIMITED", "AI service is temporarily busy. Please try again later.", HttpStatus.SERVICE_UNAVAILABLE),
    AI_PROVIDER_CIRCUIT_OPEN("AI_PROVIDER_CIRCUIT_OPEN", "AI service is temporarily unavailable while recovering. Please try again shortly.", HttpStatus.SERVICE_UNAVAILABLE),
    USER_NOT_FOUND("USER_NOT_FOUND", "User not found", HttpStatus.NOT_FOUND),
    USERNAME_ALREADY_EXISTS("USERNAME_ALREADY_EXISTS", "Username is already taken", HttpStatus.CONFLICT),
    EMAIL_ALREADY_EXISTS("EMAIL_ALREADY_EXISTS", "Email is already registered", HttpStatus.CONFLICT),
    INVALID_CREDENTIALS("INVALID_CREDENTIALS", "Invalid username/email or password", HttpStatus.UNAUTHORIZED),
    REFRESH_TOKEN_EXPIRED("REFRESH_TOKEN_EXPIRED", "Refresh token has expired", HttpStatus.UNAUTHORIZED),
    REFRESH_TOKEN_INVALID("REFRESH_TOKEN_INVALID", "Invalid or revoked refresh token", HttpStatus.UNAUTHORIZED),
    INVALID_OLD_PASSWORD("INVALID_OLD_PASSWORD", "Old password is incorrect", HttpStatus.BAD_REQUEST),
    INVALID_RESET_TOKEN("INVALID_RESET_TOKEN", "Invalid or expired reset token", HttpStatus.BAD_REQUEST),
    TOO_MANY_REQUESTS("TOO_MANY_REQUESTS", "Too many requests. Please try again later.", HttpStatus.TOO_MANY_REQUESTS),
    REQUEST_TOO_LARGE("REQUEST_TOO_LARGE", "Request body exceeds the supported size.", HttpStatus.CONTENT_TOO_LARGE),
    UNSUPPORTED_MEDIA_TYPE("UNSUPPORTED_MEDIA_TYPE", "Attachment media type is unsupported.", HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    FARM_CHAT_CONVERSATION_NOT_FOUND("FARM_CHAT_CONVERSATION_NOT_FOUND", "Farm chat conversation not found", HttpStatus.NOT_FOUND),
    
    // Passkey Errors
    PASSKEY_REGISTRATION_FAILED("PASSKEY_REGISTRATION_FAILED", "Passkey registration failed", HttpStatus.BAD_REQUEST),
    PASSKEY_LOGIN_FAILED("PASSKEY_LOGIN_FAILED", "Passkey authentication failed", HttpStatus.UNAUTHORIZED),
    PASSKEY_NOT_FOUND("PASSKEY_NOT_FOUND", "Passkey not found", HttpStatus.NOT_FOUND),
    
    // System Errors
    INTERNAL_SERVER_ERROR("INTERNAL_SERVER_ERROR", "Internal server error occurred", HttpStatus.INTERNAL_SERVER_ERROR);

    private final String code;
    private final String defaultMessage;
    private final HttpStatus httpStatus;

    ErrorCode(String code, String defaultMessage, HttpStatus httpStatus) {
        this.code = code;
        this.defaultMessage = defaultMessage;
        this.httpStatus = httpStatus;
    }
}
