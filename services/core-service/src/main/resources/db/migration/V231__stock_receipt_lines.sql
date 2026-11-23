-- One delivery brings several items: a Nhập kho task has lines, each counted on its own number step (the line_no-th
-- number step of the task, in order), booked as its own receipt once the owner accepts.
ALTER TABLE stock_receipt_orders ADD COLUMN line_no INTEGER NOT NULL DEFAULT 0 CHECK (line_no >= 0 AND line_no < 20);
ALTER TABLE stock_receipt_orders DROP CONSTRAINT stock_receipt_orders_pkey;
ALTER TABLE stock_receipt_orders ADD PRIMARY KEY (work_task_id, line_no);
