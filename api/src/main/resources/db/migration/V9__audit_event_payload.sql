-- ----------------------------------------------------------------------------
-- V9: the audit hash chain covers the full canonical audit event (TASKS.md task 37).
-- ENTITY_ID identifies the changed row. PAYLOAD_VERSION tells AuditService which
-- payload format a row hash uses: 1 = the original format (schema, table, action,
-- rows, time), 2 = every column of the event, length-prefixed. Existing rows keep
-- version 1 and stay verifiable.
-- ----------------------------------------------------------------------------
alter table AUDIT.AUDIT_LOG add column ENTITY_ID varchar(255);
alter table AUDIT.AUDIT_LOG add column PAYLOAD_VERSION integer default 1 not null;
