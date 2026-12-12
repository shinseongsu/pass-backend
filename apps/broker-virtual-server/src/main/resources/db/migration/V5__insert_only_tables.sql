-- 아키텍처 점검 E-2 (2026-12-09 5회차): audit tables are insert-only in the database itself, not only by habit of the code.
-- MySQL has no "UPDATE on every table but these" grant, so each such table refuses UPDATE and DELETE with a trigger
-- (the app account has TRIGGER on its own schema, infra/mysql/init/10-accounts.sh; binlog needs log_bin_trust_function_creators).
CREATE TRIGGER ledger_entry_no_update BEFORE UPDATE ON ledger_entry FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entry is insert-only';
CREATE TRIGGER ledger_entry_no_delete BEFORE DELETE ON ledger_entry FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'ledger_entry is insert-only';
CREATE TRIGGER virtual_fill_no_update BEFORE UPDATE ON virtual_fill FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'virtual_fill is insert-only';
CREATE TRIGGER virtual_fill_no_delete BEFORE DELETE ON virtual_fill FOR EACH ROW
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'virtual_fill is insert-only';
