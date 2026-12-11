-- Схема "authorization": слово AUTHORIZATION зарезервировано в PostgreSQL (CREATE SCHEMA AUTHORIZATION ...),
-- поэтому имя обязательно в кавычках — так же, как в User.@Table(schema) и application-prod.yaml.
CREATE SCHEMA IF NOT EXISTS "authorization";

