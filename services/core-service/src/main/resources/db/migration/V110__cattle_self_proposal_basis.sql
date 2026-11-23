-- Additive only: historical payloads, fingerprints and approval modes stay unchanged.
ALTER TABLE agent_action_proposals ADD COLUMN execution_basis JSONB;
ALTER TABLE agent_action_proposals
    DROP CONSTRAINT agent_action_proposals_tool_name_check,
    ADD CONSTRAINT agent_action_proposals_tool_name_check CHECK (tool_name IN (
        'care_schedule.create','feeding_schedule.create','vaccination_schedule.create','work_task.create',
        'sale_plan.create','feeding_log.create','care_record.create','vaccination_record.create',
        'growth_record.create','cattle_movement.create')),
    ADD CONSTRAINT ck_cattle_self_proposal_basis CHECK (
        (tool_name NOT IN ('growth_record.create','cattle_movement.create') AND execution_basis IS NULL)
        OR (tool_name IN ('growth_record.create','cattle_movement.create') AND approval_mode='SELF' AND target_kind='CATTLE'
            AND execution_basis IS NOT NULL AND octet_length(execution_basis::text)<=2048
            AND COALESCE(
                jsonb_typeof(execution_basis)='object'
                AND execution_basis ?& ARRAY['schemaVersion','cattleId','cattleCode','status','entryDate','fromBarnId','movementCount']
                AND execution_basis - ARRAY['schemaVersion','cattleId','cattleCode','status','entryDate','fromBarnId','movementCount'] = '{}'::jsonb
                AND execution_basis->'schemaVersion'='1'::jsonb
                AND execution_basis->>'cattleId'=target_id::text
                AND jsonb_typeof(execution_basis->'cattleCode')='string'
                AND length(execution_basis->>'cattleCode') BETWEEN 1 AND 80
                AND execution_basis->>'status'='ACTIVE'
                AND execution_basis->>'entryDate' ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
                AND (tool_name='growth_record.create' AND execution_basis->'movementCount'='null'::jsonb
                        AND execution_basis->'fromBarnId'='null'::jsonb
                    OR tool_name='cattle_movement.create'
                        AND jsonb_typeof(execution_basis->'movementCount')='number'
                        AND execution_basis->>'movementCount' ~ '^[0-9]+$'
                        AND (execution_basis->'fromBarnId'='null'::jsonb
                            OR execution_basis->>'fromBarnId' ~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$')),
                false)
        )
    );

CREATE FUNCTION prevent_cattle_proposal_basis_rewrite() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.execution_basis IS DISTINCT FROM OLD.execution_basis THEN
        RAISE EXCEPTION 'Proposal execution basis is immutable' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_cattle_proposal_basis_immutable BEFORE UPDATE ON agent_action_proposals
    FOR EACH ROW EXECUTE FUNCTION prevent_cattle_proposal_basis_rewrite();
