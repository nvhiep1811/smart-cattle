-- A care method (phương pháp nuôi) names the breed it is for, so intake suggests the method of the breed coming in.
ALTER TABLE care_templates ADD COLUMN breed VARCHAR(100);
