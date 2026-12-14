-- Dimlu P1 清理脚本：仅本地 / 测试环境使用，生产禁用。
-- 依据 P1-SPEC.md §8.3。删除顺序为建表顺序的反序（外键依赖）。
DROP TABLE IF EXISTS api_write_audit    CASCADE;
DROP TABLE IF EXISTS api_keys           CASCADE;
DROP TABLE IF EXISTS data_connections   CASCADE;
DROP TABLE IF EXISTS data_rows          CASCADE;
DROP TABLE IF EXISTS refresh_tokens      CASCADE;
DROP TABLE IF EXISTS users               CASCADE;
DROP TABLE IF EXISTS idempotency_key    CASCADE;
DROP TABLE IF EXISTS deployment_pointer CASCADE;
DROP TABLE IF EXISTS release            CASCADE;
DROP TABLE IF EXISTS revision           CASCADE;
DROP TABLE IF EXISTS draft              CASCADE;
DROP TABLE IF EXISTS app                CASCADE;
