-- Distinguish no farm-local revocation from a real cutoff at legacy generation zero.
-- NULL marks pre-cutover events whose presence bit cannot be reconstructed safely.
ALTER TABLE notification_events ADD COLUMN recipient_had_authentication_cutoff BOOLEAN;
