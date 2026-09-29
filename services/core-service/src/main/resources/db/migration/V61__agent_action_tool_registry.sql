-- Keep the existing payload-size bound, foreign keys and event contract intact.
-- Only the closed action-tool and target-kind allowlists expand here.
ALTER TABLE agent_action_proposals
    DROP CONSTRAINT agent_action_proposals_tool_name_check,
    ADD CONSTRAINT agent_action_proposals_tool_name_check
        CHECK (tool_name IN (
            'care_schedule.create',
            'feeding_schedule.create',
            'vaccination_schedule.create',
            'work_task.create',
            'sale_plan.create',
            'feeding_log.create',
            'care_record.create',
            'vaccination_record.create'
        ));

ALTER TABLE agent_action_proposals
    DROP CONSTRAINT agent_action_proposals_target_kind_check,
    ADD CONSTRAINT agent_action_proposals_target_kind_check
        CHECK (target_kind IN ('FARM', 'BARN', 'CATTLE'));
