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

-- Service ownership is enforced by database grants, including on the primary.
SELECT 'CREATE ROLE recruitment_writer LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'recruitment_writer') \gexec
ALTER ROLE recruitment_writer PASSWORD :'recruitment_writer_password';
GRANT CONNECT ON DATABASE jobfinder TO recruitment_writer;
GRANT USAGE ON SCHEMA jobfinder TO recruitment_writer;
SELECT 'CREATE ROLE recruitment_reader LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'recruitment_reader') \gexec
ALTER ROLE recruitment_reader PASSWORD :'recruitment_reader_password';
GRANT CONNECT ON DATABASE jobfinder TO recruitment_reader;
ALTER ROLE recruitment_reader SET default_transaction_read_only = on;
GRANT USAGE ON SCHEMA jobfinder TO recruitment_reader;
SELECT 'CREATE ROLE accounts_writer LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'accounts_writer') \gexec
ALTER ROLE accounts_writer PASSWORD :'accounts_writer_password';
GRANT CONNECT ON DATABASE jobfinder TO accounts_writer;
GRANT USAGE ON SCHEMA jobfinder, accounts TO accounts_writer;
SELECT 'CREATE ROLE accounts_reader LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'accounts_reader') \gexec
ALTER ROLE accounts_reader PASSWORD :'accounts_reader_password';
GRANT CONNECT ON DATABASE jobfinder TO accounts_reader;
ALTER ROLE accounts_reader SET default_transaction_read_only = on;
GRANT USAGE ON SCHEMA jobfinder, accounts TO accounts_reader;
SELECT 'CREATE ROLE matching_writer LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'matching_writer') \gexec
ALTER ROLE matching_writer PASSWORD :'matching_writer_password';
GRANT CONNECT ON DATABASE jobfinder TO matching_writer;
GRANT USAGE ON SCHEMA matching TO matching_writer;
SELECT 'CREATE ROLE matching_reader LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'matching_reader') \gexec
ALTER ROLE matching_reader PASSWORD :'matching_reader_password';
GRANT CONNECT ON DATABASE jobfinder TO matching_reader;
ALTER ROLE matching_reader SET default_transaction_read_only = on;
GRANT USAGE ON SCHEMA matching TO matching_reader;
GRANT SELECT,INSERT,UPDATE,DELETE ON jobfinder.applicants,jobfinder.employers TO accounts_writer;
GRANT SELECT ON jobfinder.applicants,jobfinder.employers TO accounts_reader;
GRANT USAGE,SELECT ON SEQUENCE jobfinder.applicants_id_seq,jobfinder.employers_id_seq TO accounts_writer;
GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA accounts TO accounts_writer;
GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA matching TO matching_writer;
GRANT SELECT ON ALL TABLES IN SCHEMA matching TO matching_reader;
SELECT format('GRANT SELECT,INSERT,UPDATE,DELETE ON TABLE jobfinder.%I TO recruitment_writer',tablename)
FROM pg_tables WHERE schemaname='jobfinder' AND tablename NOT IN ('applicants','employers','flyway_schema_history') \gexec
SELECT format('GRANT SELECT ON TABLE jobfinder.%I TO recruitment_reader',tablename)
FROM pg_tables WHERE schemaname='jobfinder' AND tablename NOT IN ('applicants','employers','flyway_schema_history') \gexec
SELECT format('GRANT USAGE,SELECT ON SEQUENCE jobfinder.%I TO recruitment_writer',sequencename)
FROM pg_sequences WHERE schemaname='jobfinder' AND sequencename NOT IN ('applicants_id_seq','employers_id_seq') \gexec
