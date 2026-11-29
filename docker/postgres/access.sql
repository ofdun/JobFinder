\set ON_ERROR_STOP on
SELECT 'CREATE ROLE jobfinder_reader LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'jobfinder_reader') \gexec
SELECT 'CREATE ROLE replicator REPLICATION LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'replicator') \gexec
ALTER ROLE jobfinder_reader PASSWORD :'reader_password';
ALTER ROLE replicator PASSWORD :'replication_password';
ALTER ROLE jobfinder_reader SET default_transaction_read_only = on;
GRANT CONNECT ON DATABASE jobfinder TO jobfinder_reader;
GRANT USAGE ON SCHEMA jobfinder TO jobfinder_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA jobfinder TO jobfinder_reader;
GRANT SELECT ON ALL SEQUENCES IN SCHEMA jobfinder TO jobfinder_reader;
ALTER DEFAULT PRIVILEGES FOR ROLE "user" IN SCHEMA jobfinder GRANT SELECT ON TABLES TO jobfinder_reader;
ALTER DEFAULT PRIVILEGES FOR ROLE "user" IN SCHEMA jobfinder GRANT SELECT ON SEQUENCES TO jobfinder_reader;
SELECT pg_create_physical_replication_slot('jobfinder_mirror')
WHERE NOT EXISTS (SELECT FROM pg_replication_slots WHERE slot_name = 'jobfinder_mirror');
