-- Profile and barn rows belong to the membership, like farm_worker_invitations (V69): they go with it.
ALTER TABLE farm_worker_profiles
    DROP CONSTRAINT farm_worker_profiles_farm_id_membership_id_fkey,
    ADD CONSTRAINT farm_worker_profiles_farm_id_membership_id_fkey
        FOREIGN KEY (farm_id, membership_id) REFERENCES farm_memberships(farm_id, id) ON DELETE CASCADE;
ALTER TABLE farm_worker_barns
    DROP CONSTRAINT farm_worker_barns_farm_id_membership_id_fkey,
    ADD CONSTRAINT farm_worker_barns_farm_id_membership_id_fkey
        FOREIGN KEY (farm_id, membership_id) REFERENCES farm_memberships(farm_id, id) ON DELETE CASCADE,
    DROP CONSTRAINT farm_worker_barns_farm_id_barn_id_fkey,
    ADD CONSTRAINT farm_worker_barns_farm_id_barn_id_fkey
        FOREIGN KEY (farm_id, barn_id) REFERENCES barns(farm_id, id) ON DELETE CASCADE;
