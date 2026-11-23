-- An intake names what one cow costs (0 for cows given free): accepting it makes that each cow's purchase price, which the
-- lot's profit counts. A missing price used to become 0 and made the lot look more profitable than it was. NOT VALID: an
-- intake given before this keeps its row; accepting one without a price is refused instead.
ALTER TABLE intake_orders
    ADD CONSTRAINT ck_intake_price_given CHECK (price_per_head IS NOT NULL) NOT VALID;
