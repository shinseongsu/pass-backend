-- 아키텍처 점검 E-2 (2026-12-09 5회차): audit tables are insert-only in the database itself, not only by habit of the code.
-- MySQL has no "UPDATE on every table but these" grant, so each such table refuses UPDATE and DELETE with a trigger
-- (the app account has TRIGGER on its own schema, infra/mysql/init/10-accounts.sh; binlog needs log_bin_trust_function_creators).
CREATE TRIGGER order_event_no_update BEFORE UPDATE ON order_event FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'order_event is insert-only';
CREATE TRIGGER order_event_no_delete BEFORE DELETE ON order_event FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'order_event is insert-only';
