WITH credential AS MATERIALIZED (SELECT crypt('load-password', '$2a$10$abcdefghijklmnopqrstuu') AS hash)
INSERT INTO jobfinder.employers(id, name, email, password_hash, address, location_id)
SELECT 1000 + n, 'Load employer ' || n, 'load-employer-' || n || '@example.test', credential.hash, 'Test', 1
FROM generate_series(1, 1000) AS n CROSS JOIN credential;
UPDATE jobfinder.vacancies SET employer_id = id WHERE id BETWEEN 1001 AND 2000;
SELECT setval(pg_get_serial_sequence('jobfinder.employers', 'id'), (SELECT max(id) FROM jobfinder.employers));
