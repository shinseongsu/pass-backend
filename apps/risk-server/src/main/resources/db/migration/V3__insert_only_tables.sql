-- 아키텍처 점검 E-2 (2026-12-09 5회차): audit tables are insert-only in the database itself, not only by habit of the code.
-- MySQL has no "UPDATE on every table but these" grant, so each such table refuses UPDATE and DELETE with a trigger
-- (the app account has TRIGGER on its own schema, infra/mysql/init/10-accounts.sh; binlog needs log_bin_trust_function_creators).
CREATE TRIGGER kill_switch_history_no_update BEFORE UPDATE ON kill_switch_history FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'kill_switch_history is insert-only';
CREATE TRIGGER kill_switch_history_no_delete BEFORE DELETE ON kill_switch_history FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'kill_switch_history is insert-only';
CREATE TRIGGER risk_check_no_update BEFORE UPDATE ON risk_check FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'risk_check is insert-only';
CREATE TRIGGER risk_check_no_delete BEFORE DELETE ON risk_check FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'risk_check is insert-only';
