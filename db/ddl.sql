-- openlog audit table
--
-- This script targets MySQL/MariaDB-compatible databases.
-- The application supplies identifiers and timestamps; the script does not use
-- database-specific time or identifier functions.

CREATE TABLE openlog_audit_logs
(
  id                   varchar(36)   NOT NULL COMMENT 'Primary key, UUID supplied by the application',
  business_type        varchar(64)   DEFAULT NULL COMMENT 'Business type string',
  business_key_name    varchar(128)  DEFAULT NULL COMMENT 'Human-readable business key name',
  business_key         varchar(256)  DEFAULT NULL COMMENT 'Resolved business key value',
  business_key_source  varchar(16)   DEFAULT NULL COMMENT 'IN_PARAM or OUT_PARAM',
  business_key_path    varchar(512)  DEFAULT NULL COMMENT 'Matched SpEL expression',
  operation_type       varchar(16)   DEFAULT NULL COMMENT 'ADD, UPDATE, DELETE, or QUERY',
  operation_result     varchar(16)   DEFAULT NULL COMMENT 'SUCCESS, FAILURE, or UNKNOWN',
  user_id              varchar(64)   DEFAULT NULL COMMENT 'Application-provided operator identifier',
  user_type            varchar(16)   DEFAULT NULL COMMENT 'HUMAN or SYSTEM',
  client_ip            varchar(64)   DEFAULT NULL COMMENT 'Resolved client address; forwarded headers are not identity proof',
  trace_id             varchar(128)  DEFAULT NULL COMMENT 'Correlation identifier',
  application_name     varchar(128)  DEFAULT NULL COMMENT 'Application name supplied by the host application',
  business_description varchar(512)  DEFAULT NULL COMMENT 'Description from the annotation',
  class_name           varchar(512)  DEFAULT NULL COMMENT 'Intercepted class name',
  method_name          varchar(128)  DEFAULT NULL COMMENT 'Intercepted method name',
  input_param          longtext               COMMENT 'Selected input values; configure masking for sensitive fields',
  output_param         longtext               COMMENT 'Selected output values; configure masking for sensitive fields',
  exception_type       varchar(512)  DEFAULT NULL COMMENT 'Exception class name when an exception occurs',
  exception_summary    longtext               COMMENT 'Exception summary',
  failure_reason       longtext               COMMENT 'Business failure reason',
  operation_time       datetime(3)   DEFAULT NULL COMMENT 'Technical operation time',
  system_timezone      varchar(64)   DEFAULT NULL COMMENT 'JVM time-zone identifier',
  created_time         datetime(3)   DEFAULT NULL COMMENT 'Record creation time',
  last_update_time     datetime(3)   DEFAULT NULL COMMENT 'Record last-update time',
  PRIMARY KEY (id),
  KEY idx_openlog_audit_logs_operation_time (operation_time)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = 'openlog operation audit records';

-- The table is additive. Before dropping it, archive or otherwise review the
-- records according to the deployment retention policy.
-- DROP TABLE openlog_audit_logs;
