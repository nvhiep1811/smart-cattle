-- Pages of a paper are bound in sets, as the attachment module binds each target once and five files a time: saving a
-- paper, or adding pages forgotten, binds one set (or more) of its pages; positions run on across the paper's sets.
CREATE TABLE lot_document_page_sets (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    document_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (document_id, farm_id, work_task_id) REFERENCES lot_documents(id, farm_id, work_task_id),
    UNIQUE (id, farm_id, work_task_id, document_id)
);
ALTER TABLE lot_document_pages ADD COLUMN set_id UUID NOT NULL;
ALTER TABLE lot_document_pages ADD CONSTRAINT fk_lot_document_page_set
    FOREIGN KEY (set_id, farm_id, work_task_id, document_id) REFERENCES lot_document_page_sets(id, farm_id, work_task_id, document_id);
CREATE INDEX idx_lot_document_pages_set ON lot_document_pages(set_id);
