-- UPDATE_CLASSIFICATION has 21 characters; preserve existing audit rows and constraints.
ALTER TABLE support_ticket_audit_logs ALTER COLUMN action TYPE VARCHAR(40);
