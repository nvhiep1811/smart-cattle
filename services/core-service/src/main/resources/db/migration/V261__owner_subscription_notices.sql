-- The account occurrence survives notification retention and a change of anchor farm.
CREATE TABLE owner_subscription_notice_receipts (
    owner_user_id UUID NOT NULL REFERENCES users(id),
    term_id UUID NOT NULL REFERENCES owner_plan_terms(id),
    code VARCHAR(64) NOT NULL,
    occurrence VARCHAR(200) NOT NULL,
    PRIMARY KEY(owner_user_id,term_id,code,occurrence)
);
CREATE INDEX idx_owner_plan_paid_notice_due ON owner_plan_terms(expires_at,owner_user_id)
    WHERE price_vnd>0 AND expires_at IS NOT NULL;
