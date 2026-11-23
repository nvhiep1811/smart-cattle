-- A lot's own method (design: tách phương pháp một lần, 2026-11-15). The first change to a lot's cow work makes it differ
-- from the method it follows: the lot then runs on a method of its own, named by the owner, split off from that one and
-- kept as the lot's plan from then on (later lots may pick it too). forked_from: the method it was split from;
-- split_for_batch_id: the lot whose plan writes through to it.
ALTER TABLE care_templates ADD COLUMN forked_from UUID REFERENCES care_templates(id) ON DELETE SET NULL;
ALTER TABLE care_templates ADD COLUMN split_for_batch_id UUID REFERENCES production_batches(id) ON DELETE SET NULL;
CREATE UNIQUE INDEX uq_care_templates_split_for_batch ON care_templates(split_for_batch_id) WHERE split_for_batch_id IS NOT NULL;
