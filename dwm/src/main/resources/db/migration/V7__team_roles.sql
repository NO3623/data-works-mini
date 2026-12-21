-- Team roles: OWNER -> ADMIN and add TESTER (管理员 / 开发人员 / 测试人员 / 只读人员).
-- V1 stays immutable; this is a forward-only migration.

ALTER TABLE dwm.team_member DROP CONSTRAINT IF EXISTS team_member_team_role_check;

UPDATE dwm.team_member SET team_role = 'ADMIN' WHERE team_role = 'OWNER';

ALTER TABLE dwm.team_member ADD CONSTRAINT team_member_team_role_check
    CHECK (team_role IN ('ADMIN', 'DEVELOPER', 'TESTER', 'VIEWER'));
