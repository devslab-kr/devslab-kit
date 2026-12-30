-- Grant rows used to have no foreign keys to the role or permission they point at, so
-- deleting a role or a permission left its grant rows behind. Everyone who had held a
-- deleted role kept its permissions, because the permission lookup never checked that the
-- role still existed.
--
-- Step 1 removes the rows that already point at a role or permission that is gone. It runs
-- first so that step 2 cannot fail on a database that has such rows.
-- Step 2 adds the missing foreign keys with ON DELETE CASCADE, so the database removes the
-- dependents from now on even when a delete bypasses the kit's services.
--
-- The whole file runs in one transaction. Adding a foreign key takes a brief lock on both
-- tables and checks every existing row; these tables are small.
--
-- user_id columns are deliberately left without a foreign key. platform_user_role and
-- platform_user_group can hold ids of users that live outside platform_user_account (an
-- application that brings its own identity), and this file cannot tell those apart from
-- leftovers of a deleted account. Deleting an account through the kit removes its rows in
-- the service layer instead.

-- 1. Remove orphans ------------------------------------------------------------------------

DELETE FROM platform_user_role ur
 WHERE NOT EXISTS (SELECT 1 FROM platform_role r WHERE r.id = ur.role_id);

DELETE FROM platform_role_permission rp
 WHERE NOT EXISTS (SELECT 1 FROM platform_role r WHERE r.id = rp.role_id)
    OR NOT EXISTS (SELECT 1 FROM platform_permission p WHERE p.id = rp.permission_id);

DELETE FROM platform_group_role gr
 WHERE NOT EXISTS (SELECT 1 FROM platform_role r WHERE r.id = gr.role_id);

-- 2. Add the missing foreign keys ----------------------------------------------------------

ALTER TABLE platform_user_role
    ADD CONSTRAINT fk_platform_user_role_role
        FOREIGN KEY (role_id) REFERENCES platform_role(id) ON DELETE CASCADE;

ALTER TABLE platform_role_permission
    ADD CONSTRAINT fk_platform_role_permission_role
        FOREIGN KEY (role_id) REFERENCES platform_role(id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_platform_role_permission_permission
        FOREIGN KEY (permission_id) REFERENCES platform_permission(id) ON DELETE CASCADE;

CREATE INDEX IF NOT EXISTS idx_platform_role_permission_permission
    ON platform_role_permission(permission_id);

ALTER TABLE platform_group_role
    ADD CONSTRAINT fk_platform_group_role_role
        FOREIGN KEY (role_id) REFERENCES platform_role(id) ON DELETE CASCADE;
