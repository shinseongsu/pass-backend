-- 09 4.2 "At most one OPEN per (user, market)", now enforced by the database (보안 점검 2026-12-09 S-15).
-- Before this, several first reads at the same moment each opened a full set of accounts with the opening cash.
-- `open_user_id` is the user only while the account is OPEN (NULL when CLOSED), so closed accounts never collide.
ALTER TABLE virtual_account
  ADD COLUMN open_user_id CHAR(36) GENERATED ALWAYS AS (IF(status = 'OPEN', user_id, NULL)) VIRTUAL,
  ADD UNIQUE KEY uk_virtual_account_open (open_user_id, market);
