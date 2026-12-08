-- Chủ trại tự nhập (đợt 1a): phiếu nhập không gắn việc, bò vào đàn ngay lúc lưu.
ALTER TABLE intake_orders ALTER COLUMN work_task_id DROP NOT NULL;
ALTER TABLE intake_orders ADD COLUMN self_entered BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE intake_orders ADD CONSTRAINT ck_intake_self_entered CHECK (self_entered = (work_task_id IS NULL));
