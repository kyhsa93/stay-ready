START TRANSACTION;
SET @observed = UTC_TIMESTAMP(6);
SET @today = DATE(@observed + INTERVAL 9 HOUR);

INSERT INTO mock_room (property_id, room_id, label, grade) VALUES
    ('p1', '1203', '1203', 'A'), ('p1', '1205', '1205', 'A'),
    ('p1', '1207', '1207', 'A'), ('p1', '1209', '1209', 'A'),
    ('p2', '801', '801', 'A'), ('p2', '802', '802', 'A');

INSERT INTO arrival (
    property_id, reservation_id, reservation_version, assignment_version,
    room_id, required_room_grade, check_in_at, check_in_date, check_out_date,
    reservation_status, readiness, priority, last_checked_at, check_generation
)
SELECT property_id, CONCAT('SAMPLE-', room_id), 1, 1, room_id, grade,
       TIMESTAMP(@today, '07:00:00'), @today, @today + INTERVAL 1 DAY,
       'confirmed', IF(room_id IN ('1203', '801'), 'ready', 'not-ready'),
       CASE WHEN room_id = '1207' THEN 'urgent' WHEN room_id IN ('1203', '801') THEN 'normal' ELSE 'watch' END, @observed, 1
FROM mock_room WHERE room_id <> '1209';

INSERT INTO mock_reservation (
    property_id, reservation_id, reservation_version, assignment_version, status,
    required_grade, check_in_at, check_in_date, check_out_date, observed_at
)
SELECT property_id, reservation_id, reservation_version, assignment_version, reservation_status,
       required_room_grade, check_in_at, check_in_date, check_out_date, @observed
FROM arrival;

INSERT INTO mock_assignment (property_id, reservation_id, room_id, starts_on, ends_on, origin)
SELECT property_id, reservation_id, room_id, check_in_date, check_out_date, 'import'
FROM arrival;

INSERT INTO mock_room_condition (
    property_id, room_id, cleaned, inspected, out_of_service, assignee_id, source_version, observed_at
)
SELECT property_id, room_id, room_id NOT IN ('1205', '802'), 1, room_id = '1207', 'staff', 1, @observed
FROM mock_room;

INSERT INTO mock_access_grant (
    property_id, grant_id, reservation_id, assignment_version, room_id, prepare_key, prepared_at, source_version
)
SELECT property_id, CONCAT('g-', reservation_id), reservation_id, assignment_version, room_id,
       CONCAT('seed-grant-', reservation_id), @observed, 1
FROM arrival;

INSERT INTO mock_guest_notice (
    property_id, operation_key, reservation_id, assignment_version, room_id,
    notice_kind, status, notice_id, dispatched_at, source_version
)
SELECT property_id, CONCAT('seed-notice-', reservation_id), reservation_id, assignment_version, room_id,
       'initial', 'succeeded', CONCAT('n-', reservation_id), @observed, 1
FROM arrival;

INSERT INTO readiness_check (
    check_id, property_id, reservation_id, generation, trigger_kind,
    assignment_version, notice_id, requested_at, finished_at, status, verdict
)
SELECT CONCAT(property_id, '-', reservation_id), property_id, reservation_id,
       check_generation, 'scheduled', assignment_version, CONCAT('n-', reservation_id), @observed, @observed, 'completed', readiness
FROM arrival;

INSERT INTO condition_observation (
    check_id, condition_kind, status, reason_code, observed_at, last_confirmed_at
)
SELECT check_id, kind, IF(issue IS NULL, 'met', 'unmet'), issue, @observed, @observed
FROM (
    SELECT check_id, kind,
           CASE WHEN reservation_id = 'SAMPLE-1207' AND kind = 'assignment' THEN 'out-of-service'
                WHEN reservation_id IN ('SAMPLE-1205', 'SAMPLE-802') AND kind = 'housekeeping' THEN 'cleaning-incomplete'
           END AS issue
    FROM readiness_check
    CROSS JOIN (
        SELECT 'reservation' AS kind UNION ALL SELECT 'assignment' UNION ALL
        SELECT 'housekeeping' UNION ALL SELECT 'access' UNION ALL SELECT 'notice'
    ) AS conditions
) AS observations;

INSERT INTO readiness_problem (problem_id, property_id, reservation_id, target_key, reason_code, opened_at)
VALUES ('fault-1207', 'p1', 'SAMPLE-1207', '1207', 'out-of-service', @observed);

INSERT INTO change_case (
    change_id, property_id, reservation_id, problem_id, original_room_id, stage, created_at, updated_at
)
VALUES ('change-1207', 'p1', 'SAMPLE-1207', 'fault-1207', '1207', 'review', @observed, @observed);

INSERT INTO reservation_history (property_id, reservation_id, change_id, occurred_at, kind, result, reason)
VALUES ('p1', 'SAMPLE-1207', 'change-1207', @observed, 'room-change', 'review', 'out-of-service');
COMMIT;
