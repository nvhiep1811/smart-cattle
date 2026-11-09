-- Phiếu xuất bán: the owner hands a sale plan's weighing to a worker as one work task (each cow's ear tag and weight
-- on the field app); the owner then sells at those weights. A cancelled task can be handed out again.
ALTER TABLE sale_plans ADD COLUMN weigh_task_id UUID REFERENCES work_tasks(id);
