-- Feeding counts the whole bags poured and checks them against the lot's ration (V213, design: cho ăn ba bước). The
-- open bags left in a barn (V136, the old BAGS check) are not kept or read any more.
DROP TABLE IF EXISTS barn_feed_bags;
