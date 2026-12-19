WITH all_samples AS (
    SELECT a.check_in_date, m.reservation_id AS source_id, m.check_in_date AS source_date
    FROM arrival a
    LEFT JOIN mock_reservation m USING (property_id, reservation_id)
    WHERE a.reservation_status = 'confirmed' AND (
           (a.property_id = 'p1' AND a.reservation_id REGEXP '^SAMPLE-((120[357]|13(0[1-9]|1[0-7]))(-D[0-9]{8})?|1303(-D[0-9]{8})?-[1-9][0-9]*)$')
        OR (a.property_id = 'p2' AND a.reservation_id REGEXP '^SAMPLE-((80[12]|9(0[1-9]|1[0-8]))(-D[0-9]{8})?|903(-D[0-9]{8})?-[1-9][0-9]*)$')
       )
), sample AS (
    SELECT * FROM all_samples
    WHERE check_in_date = (SELECT MAX(check_in_date) FROM all_samples)
), summary AS (
    SELECT COUNT(*) AS arrivals, COUNT(source_id) AS sources,
           COUNT(CASE WHEN check_in_date = DATE(UTC_TIMESTAMP() + INTERVAL 9 HOUR)
                      AND check_in_date = source_date THEN 1 END) AS today,
           COUNT(CASE WHEN check_in_date = source_date THEN 1 END) AS matched,
           MAX(check_in_date) AS last_date
    FROM sample
)
SELECT CASE
         WHEN NOT EXISTS (SELECT 1 FROM arrival) AND NOT EXISTS (SELECT 1 FROM mock_reservation) THEN 'empty'
         WHEN arrivals <> 40 OR sources <> 40 THEN 'incomplete'
         WHEN today = 40 THEN 'today'
         WHEN matched = 40 AND last_date < DATE(UTC_TIMESTAMP() + INTERVAL 9 HOUR) THEN 'past'
         ELSE 'date-mismatch'
       END AS sample_status, arrivals, sources, today, last_date
FROM summary;
