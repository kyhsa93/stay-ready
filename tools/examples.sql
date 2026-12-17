WITH sample AS (
    SELECT a.check_in_date, m.reservation_id AS source_id, m.check_in_date AS source_date
    FROM arrival a
    LEFT JOIN mock_reservation m USING (property_id, reservation_id)
    WHERE (a.property_id = 'p1' AND a.reservation_id IN ('SAMPLE-1203','SAMPLE-1205','SAMPLE-1207'))
       OR (a.property_id = 'p2' AND a.reservation_id IN ('SAMPLE-801','SAMPLE-802'))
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
         WHEN arrivals <> 5 OR sources <> 5 THEN 'incomplete'
         WHEN today = 5 THEN 'today'
         WHEN matched = 5 AND last_date < DATE(UTC_TIMESTAMP() + INTERVAL 9 HOUR) THEN 'past'
         ELSE 'date-mismatch'
       END AS sample_status, arrivals, sources, today, last_date
FROM summary;
