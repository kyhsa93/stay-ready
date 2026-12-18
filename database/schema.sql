SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED;
SET SESSION time_zone = '+00:00';

CREATE TABLE property (
    property_id VARCHAR(128) PRIMARY KEY NOT NULL,
    name VARCHAR(128) NOT NULL,
    time_zone VARCHAR(128) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE arrival (
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    reservation_version BIGINT NOT NULL CHECK (reservation_version >= 0),
    assignment_version BIGINT CHECK (assignment_version >= 0),
    room_id VARCHAR(128),
    required_room_grade VARCHAR(128) NOT NULL,
    check_in_at DATETIME(6) NOT NULL,
    check_in_date DATE NOT NULL,
    check_out_date DATE NOT NULL,
    reservation_status VARCHAR(128) NOT NULL CHECK (reservation_status IN ('confirmed','cancelled')),
    readiness VARCHAR(128) NOT NULL CHECK (readiness IN ('ready','not-ready','excluded')),
    priority VARCHAR(128) NOT NULL CHECK (priority IN ('normal','watch','urgent')),
    last_checked_at DATETIME(6),
    check_generation BIGINT NOT NULL DEFAULT 0 CHECK (check_generation >= 0),
    row_version BIGINT NOT NULL DEFAULT 0 CHECK (row_version >= 0),
    PRIMARY KEY (property_id, reservation_id),
    CHECK (check_in_date < check_out_date),
    CHECK (reservation_status <> 'cancelled' OR readiness = 'excluded'),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
CREATE INDEX arrival_by_time ON arrival(property_id,check_in_date,reservation_status,check_in_at,reservation_id);
CREATE INDEX arrival_dashboard ON arrival(property_id, check_in_date, priority, check_in_at, reservation_id);

CREATE TABLE readiness_check (
    check_id VARCHAR(128) PRIMARY KEY NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    generation BIGINT NOT NULL CHECK (generation > 0),
    trigger_kind VARCHAR(128) NOT NULL CHECK (trigger_kind IN ('manual','scheduled','event','final')),
    request_key VARCHAR(128),
    assignment_version BIGINT CHECK (assignment_version >= 0),
    notice_id VARCHAR(128),
    requested_at DATETIME(6) NOT NULL,
    finished_at DATETIME(6),
    status VARCHAR(128) NOT NULL CHECK (status IN ('pending','completed','failed','superseded')),
    verdict VARCHAR(128) CHECK (verdict IN ('ready','not-ready','excluded')),
    error_code VARCHAR(128),
    superseded_by VARCHAR(128),
    FOREIGN KEY (property_id, reservation_id) REFERENCES arrival(property_id, reservation_id),
    UNIQUE (property_id, reservation_id, check_id),
    UNIQUE (property_id, reservation_id, generation),
    UNIQUE (property_id, reservation_id, request_key),
    FOREIGN KEY (property_id, reservation_id, superseded_by)
        REFERENCES readiness_check(property_id, reservation_id, check_id),
    CHECK (trigger_kind <> 'manual' OR request_key IS NOT NULL),
    CHECK (trigger_kind <> 'final' OR (assignment_version IS NOT NULL AND notice_id IS NOT NULL)),
    CHECK ((status = 'pending') = (finished_at IS NULL)),
    CHECK ((status = 'completed') = (verdict IS NOT NULL)),
    CHECK ((status = 'failed') = (error_code IS NOT NULL)),
    CHECK ((status = 'superseded') = (superseded_by IS NOT NULL)),
    CHECK (superseded_by IS NULL OR superseded_by <> check_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
CREATE INDEX readiness_pending ON readiness_check(status,requested_at,check_id);

CREATE TABLE condition_observation (
    check_id VARCHAR(128) NOT NULL,
    condition_kind VARCHAR(128) NOT NULL CHECK (condition_kind IN ('reservation','assignment','housekeeping','access','notice')),
    status VARCHAR(128) NOT NULL CHECK (status IN ('met','unmet','unknown')),
    reason_code VARCHAR(128),
    source_id VARCHAR(128),
    source_version BIGINT CHECK (source_version >= 0),
    observed_at DATETIME(6) NOT NULL,
    last_confirmed_at DATETIME(6),
    evidence_json JSON,
    PRIMARY KEY (check_id, condition_kind),
    CHECK (status = 'met' OR reason_code IS NOT NULL),
    FOREIGN KEY (check_id) REFERENCES readiness_check(check_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE readiness_problem (
    problem_id VARCHAR(128) PRIMARY KEY NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    target_key VARCHAR(128) NOT NULL,
    reason_code VARCHAR(128) NOT NULL,
    opened_at DATETIME(6) NOT NULL,
    closed_at DATETIME(6),
    UNIQUE (property_id, reservation_id, problem_id),
    FOREIGN KEY (property_id, reservation_id) REFERENCES arrival(property_id, reservation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
ALTER TABLE readiness_problem
    ADD COLUMN one_open_problem_flag TINYINT GENERATED ALWAYS AS
        (CASE WHEN closed_at IS NULL THEN 1 ELSE NULL END) VIRTUAL,
    ADD UNIQUE INDEX one_open_problem (property_id, reservation_id, target_key, reason_code, one_open_problem_flag);

CREATE TABLE change_case (
    change_id VARCHAR(128) PRIMARY KEY NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    problem_id VARCHAR(128) NOT NULL UNIQUE,
    original_room_id VARCHAR(128),
    stage VARCHAR(128) NOT NULL CHECK (stage IN ('review','awaiting-confirmations','preparing-access',
        'dispatching-notice','rechecking','completed','blocked','cancelled')),
    blocked_reason VARCHAR(128),
    confirmed_assignment_version BIGINT CHECK (confirmed_assignment_version >= 0),
    notice_id VARCHAR(128),
    last_applied_generation BIGINT NOT NULL DEFAULT 0 CHECK (last_applied_generation >= 0),
    row_version BIGINT NOT NULL DEFAULT 0 CHECK (row_version >= 0),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE (property_id, reservation_id, change_id),
    FOREIGN KEY (property_id, reservation_id, problem_id)
        REFERENCES readiness_problem(property_id, reservation_id, problem_id),
    CHECK ((stage = 'blocked') = (blocked_reason IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE room_proposal (
    proposal_id VARCHAR(128) PRIMARY KEY NOT NULL,
    change_id VARCHAR(128) NOT NULL,
    room_id VARCHAR(128) NOT NULL,
    room_label VARCHAR(128) NOT NULL,
    expected_reservation_version BIGINT NOT NULL CHECK (expected_reservation_version >= 0),
    check_in_date DATE NOT NULL,
    check_out_date DATE NOT NULL,
    proposed_at DATETIME(6) NOT NULL,
    status VARCHAR(128) NOT NULL CHECK (status IN ('pending','approved','invalidated','superseded')),
    invalidation_reason VARCHAR(128),
    CHECK (check_in_date < check_out_date),
    CHECK (status NOT IN ('invalidated','superseded') OR invalidation_reason IS NOT NULL),
    FOREIGN KEY (change_id) REFERENCES change_case(change_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
ALTER TABLE room_proposal
    ADD COLUMN one_approved_proposal_flag TINYINT GENERATED ALWAYS AS
        (CASE WHEN status = 'approved' THEN 1 ELSE NULL END) VIRTUAL,
    ADD UNIQUE INDEX one_approved_proposal (change_id, one_approved_proposal_flag);

CREATE TABLE proposal_approval (
    proposal_id VARCHAR(128) PRIMARY KEY NOT NULL,
    approved_by VARCHAR(128) NOT NULL,
    approved_at DATETIME(6) NOT NULL,
    FOREIGN KEY (proposal_id) REFERENCES room_proposal(proposal_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE operation (
    operation_key VARCHAR(128) PRIMARY KEY,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    change_id VARCHAR(128),
    kind VARCHAR(128) NOT NULL CHECK (kind IN (
        'assignment-change', 'access-revocation', 'access-grant',
        'guest-notice', 'housekeeping-alert'
    )),
    basis_version BIGINT NOT NULL CHECK (basis_version >= 0),
    target_ref VARCHAR(128) NOT NULL,
    request_json JSON NOT NULL,
    status VARCHAR(128) NOT NULL DEFAULT 'scheduled' CHECK (status IN (
        'scheduled', 'in-flight', 'unknown', 'succeeded',
        'transient-failure', 'permanent-failure', 'cancelled'
    )),
    result_json JSON,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE (property_id, reservation_id, kind, basis_version, target_ref),
    UNIQUE (property_id, reservation_id, operation_key),
    FOREIGN KEY (property_id, reservation_id) REFERENCES arrival(property_id, reservation_id),
    FOREIGN KEY (property_id, reservation_id, change_id)
        REFERENCES change_case(property_id, reservation_id, change_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE INDEX operation_dispatch_queue ON operation(status, created_at);

CREATE TABLE operation_attempt (
    operation_key VARCHAR(128) NOT NULL,
    attempt_no BIGINT NOT NULL CHECK (attempt_no >= 0),
    status VARCHAR(128) NOT NULL CHECK (status IN (
        'scheduled', 'in-flight', 'unknown', 'succeeded',
        'transient-failure', 'permanent-failure', 'cancelled'
    )),
    scheduled_at DATETIME(6) NOT NULL,
    handed_off_at DATETIME(6),
    finished_at DATETIME(6),
    reason_code VARCHAR(128),
    PRIMARY KEY (operation_key, attempt_no),
    FOREIGN KEY (operation_key) REFERENCES operation(operation_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

ALTER TABLE operation_attempt
    ADD COLUMN operation_one_active_attempt_flag TINYINT GENERATED ALWAYS AS
        (CASE WHEN status IN ('scheduled', 'in-flight', 'unknown') THEN 1 ELSE NULL END) VIRTUAL,
    ADD UNIQUE INDEX operation_one_active_attempt (operation_key, operation_one_active_attempt_flag);
ALTER TABLE operation_attempt
    ADD COLUMN operation_one_successful_attempt_flag TINYINT GENERATED ALWAYS AS
        (CASE WHEN status = 'succeeded' THEN 1 ELSE NULL END) VIRTUAL,
    ADD UNIQUE INDEX operation_one_successful_attempt (operation_key, operation_one_successful_attempt_flag);

DELIMITER $$
CREATE TRIGGER operation_attempt_sequence BEFORE INSERT ON operation_attempt
FOR EACH ROW
BEGIN
    DECLARE parent_status VARCHAR(128);
    DECLARE next_no BIGINT;
    SELECT status INTO parent_status FROM operation
        WHERE operation_key = NEW.operation_key FOR UPDATE;
    SELECT COALESCE(MAX(attempt_no) + 1, 0) INTO next_no
        FROM operation_attempt WHERE operation_key = NEW.operation_key;
    IF NEW.attempt_no <> next_no OR (next_no > 0 AND
        (parent_status <> 'transient-failure' OR NOT EXISTS (
            SELECT 1 FROM operation_attempt WHERE operation_key = NEW.operation_key
              AND attempt_no = next_no - 1 AND status = 'transient-failure'
        ))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'invalid retry sequence or prior outcome';
    END IF;
END$$
DELIMITER ;

CREATE TABLE event_outbox (
    producer VARCHAR(128) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    envelope_json JSON NOT NULL,
    created_at DATETIME(6) NOT NULL,
    next_attempt_at DATETIME(6) NOT NULL,
    delivery_attempts BIGINT NOT NULL DEFAULT 0 CHECK (delivery_attempts >= 0),
    delivered_at DATETIME(6),
    PRIMARY KEY (producer, event_id),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE INDEX event_outbox_due ON event_outbox(delivered_at, next_attempt_at);

CREATE TABLE event_inbox (
    producer VARCHAR(128) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    envelope_json JSON NOT NULL,
    received_at DATETIME(6) NOT NULL,
    PRIMARY KEY (producer, event_id),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE INDEX inbox_notifications ON event_inbox(property_id,received_at DESC,producer,event_id);

CREATE TABLE subscriber_receipt (
    subscriber VARCHAR(128) NOT NULL CHECK (subscriber IN ('readiness', 'room-change')),
    producer VARCHAR(128) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    processed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (subscriber, producer, event_id),
    FOREIGN KEY (producer, event_id) REFERENCES event_inbox(producer, event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE reservation_history (
    history_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    change_id VARCHAR(128),
    operation_key VARCHAR(128),
    occurred_at DATETIME(6) NOT NULL,
    kind VARCHAR(128) NOT NULL,
    result VARCHAR(128) NOT NULL,
    reason TEXT,
    FOREIGN KEY (property_id, reservation_id) REFERENCES arrival(property_id, reservation_id),
    FOREIGN KEY (property_id, reservation_id, change_id)
        REFERENCES change_case(property_id, reservation_id, change_id),
    FOREIGN KEY (property_id, reservation_id, operation_key)
        REFERENCES operation(property_id, reservation_id, operation_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE INDEX reservation_history_timeline
    ON reservation_history(property_id, reservation_id, occurred_at DESC, history_id DESC);

CREATE TABLE mock_room (
    property_id VARCHAR(128) NOT NULL,
    room_id VARCHAR(128) NOT NULL,
    label VARCHAR(128) NOT NULL,
    grade VARCHAR(128) NOT NULL,
    PRIMARY KEY (property_id, room_id),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE mock_reservation (
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    reservation_version BIGINT NOT NULL CHECK (reservation_version >= 0),
    assignment_version BIGINT NOT NULL CHECK (assignment_version >= 0),
    status VARCHAR(128) NOT NULL CHECK (status IN ('confirmed', 'cancelled')),
    required_grade VARCHAR(128) NOT NULL,
    check_in_at DATETIME(6) NOT NULL,
    check_in_date DATE NOT NULL,
    check_out_date DATE NOT NULL,
    CHECK (check_in_date < check_out_date),
    observed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (property_id, reservation_id),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE mock_assignment (
    segment_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    room_id VARCHAR(128) NOT NULL,
    starts_on DATE NOT NULL,
    ends_on DATE NOT NULL,
    CHECK (starts_on < ends_on),
    origin VARCHAR(128) NOT NULL CHECK (origin IN ('import', 'approved')),
    FOREIGN KEY (property_id, reservation_id) REFERENCES mock_reservation(property_id, reservation_id),
    FOREIGN KEY (property_id, room_id) REFERENCES mock_room(property_id, room_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
CREATE INDEX mock_assignment_availability ON mock_assignment(property_id, room_id, starts_on, ends_on);

DELIMITER $$
CREATE TRIGGER mock_assignment_check_insert BEFORE INSERT ON mock_assignment
FOR EACH ROW
BEGIN
    DECLARE locked_id VARCHAR(128);
    SELECT reservation_id INTO locked_id FROM mock_reservation
        WHERE property_id = NEW.property_id AND reservation_id = NEW.reservation_id FOR UPDATE;
    SELECT room_id INTO locked_id FROM mock_room
        WHERE property_id = NEW.property_id AND room_id = NEW.room_id FOR UPDATE;
    IF NEW.origin = 'approved' AND EXISTS (
        SELECT 1 FROM mock_assignment a
        JOIN mock_reservation r USING (property_id, reservation_id)
        WHERE a.property_id = NEW.property_id AND r.status = 'confirmed'
          AND (a.room_id = NEW.room_id OR a.reservation_id = NEW.reservation_id)
          AND a.starts_on < NEW.ends_on AND NEW.starts_on < a.ends_on
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'assignment conflict';
    END IF;
END$$
CREATE TRIGGER mock_assignment_immutable BEFORE UPDATE ON mock_assignment
FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'replace assignment segments in one transaction'$$
DELIMITER ;

CREATE TABLE mock_room_condition (
    property_id VARCHAR(128) NOT NULL,
    room_id VARCHAR(128) NOT NULL,
    cleaned BIGINT NOT NULL CHECK (cleaned IN (0, 1)),
    inspected BIGINT NOT NULL CHECK (inspected IN (0, 1)),
    out_of_service BIGINT NOT NULL CHECK (out_of_service IN (0, 1)),
    assignee_id VARCHAR(128),
    source_version BIGINT NOT NULL CHECK (source_version >= 0),
    observed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (property_id, room_id),
    FOREIGN KEY (property_id, room_id) REFERENCES mock_room(property_id, room_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE mock_access_grant (
    property_id VARCHAR(128) NOT NULL,
    grant_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    assignment_version BIGINT NOT NULL CHECK (assignment_version >= 0),
    room_id VARCHAR(128) NOT NULL,
    prepare_key VARCHAR(128) NOT NULL,
    revoke_key VARCHAR(128),
    prepared_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6),
    source_version BIGINT NOT NULL CHECK (source_version >= 0),
    PRIMARY KEY (property_id, grant_id),
    UNIQUE (property_id, prepare_key),
    UNIQUE (property_id, revoke_key),
    CHECK ((revoke_key IS NULL) = (revoked_at IS NULL)),
    FOREIGN KEY (property_id, reservation_id) REFERENCES mock_reservation(property_id, reservation_id),
    FOREIGN KEY (property_id, room_id) REFERENCES mock_room(property_id, room_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE mock_guest_notice (
    property_id VARCHAR(128) NOT NULL,
    operation_key VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    assignment_version BIGINT NOT NULL CHECK (assignment_version >= 0),
    room_id VARCHAR(128) NOT NULL,
    notice_kind VARCHAR(128) NOT NULL,
    status VARCHAR(128) NOT NULL CHECK (status IN ('pending', 'succeeded', 'failed')),
    retryable BIGINT CHECK (retryable IN (0, 1)),
    notice_id VARCHAR(128),
    dispatched_at DATETIME(6),
    source_version BIGINT NOT NULL CHECK (source_version >= 0),
    PRIMARY KEY (property_id, operation_key),
    UNIQUE (property_id, notice_id),
    UNIQUE (property_id, reservation_id, assignment_version, room_id, notice_kind),
    CHECK ((status = 'failed') = (retryable IS NOT NULL)),
    CHECK ((status = 'succeeded') = (notice_id IS NOT NULL)),
    CHECK ((status = 'succeeded') = (dispatched_at IS NOT NULL)),
    FOREIGN KEY (property_id, reservation_id) REFERENCES mock_reservation(property_id, reservation_id),
    FOREIGN KEY (property_id, room_id) REFERENCES mock_room(property_id, room_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE mock_housekeeping_alert (
    property_id VARCHAR(128) NOT NULL,
    operation_key VARCHAR(128) NOT NULL,
    problem_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    room_id VARCHAR(128) NOT NULL,
    assignee_id VARCHAR(128) NOT NULL,
    priority VARCHAR(128) NOT NULL CHECK (priority IN ('watch', 'urgent')),
    sent_at DATETIME(6) NOT NULL,
    PRIMARY KEY (property_id, operation_key),
    UNIQUE (property_id, reservation_id, problem_id, priority),
    FOREIGN KEY (property_id, reservation_id) REFERENCES mock_reservation(property_id, reservation_id),
    FOREIGN KEY (property_id, room_id) REFERENCES mock_room(property_id, room_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evaluation_run (
    run_id VARCHAR(128) PRIMARY KEY NOT NULL,
    started_at DATETIME(6) NOT NULL,
    sample_size BIGINT NOT NULL CHECK (sample_size >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evaluation_property (
    run_id VARCHAR(128) NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    PRIMARY KEY (run_id, property_id),
    FOREIGN KEY (run_id) REFERENCES evaluation_run(run_id),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evaluation_sample (
    run_id VARCHAR(128) NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    check_in_at DATETIME(6) NOT NULL,
    cancelled BIGINT NOT NULL CHECK (cancelled IN (0, 1)),
    PRIMARY KEY (run_id, property_id, reservation_id),
    FOREIGN KEY (run_id, property_id) REFERENCES evaluation_property(run_id, property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evaluation_problem (
    run_id VARCHAR(128) NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    problem_id VARCHAR(128) NOT NULL,
    expected_result TEXT NOT NULL,
    PRIMARY KEY (run_id, property_id, reservation_id, problem_id),
    FOREIGN KEY (run_id, property_id, reservation_id) REFERENCES evaluation_sample(run_id, property_id, reservation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evaluation_comparison (
    run_id VARCHAR(128) NOT NULL,
    comparison_id VARCHAR(128) NOT NULL,
    exception_fraction DOUBLE NOT NULL CHECK (exception_fraction BETWEEN 0 AND 1),
    review_seconds BIGINT NOT NULL CHECK (review_seconds >= 0),
    method VARCHAR(128) NOT NULL CHECK (method IN ('full-review', 'exception-review')),
    PRIMARY KEY (run_id, comparison_id),
    FOREIGN KEY (run_id) REFERENCES evaluation_run(run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evaluation_metric (
    run_id VARCHAR(128) NOT NULL,
    comparison_id VARCHAR(128) NOT NULL,
    metric VARCHAR(128) NOT NULL CHECK (metric IN
        ('on-time-readiness', 'review-time-reduction', 'automatic-resolution', 'miss-rate', 'false-alarm-rate')),
    numerator DOUBLE NOT NULL,
    denominator DOUBLE NOT NULL CHECK (denominator >= 0),
    value DOUBLE GENERATED ALWAYS AS (numerator / NULLIF(denominator, 0)) VIRTUAL,
    PRIMARY KEY (run_id, comparison_id, metric),
    FOREIGN KEY (run_id, comparison_id) REFERENCES evaluation_comparison(run_id, comparison_id),
    CHECK (metric = 'review-time-reduction' OR numerator BETWEEN 0 AND denominator)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE evaluation_case (
    run_id VARCHAR(128) NOT NULL,
    comparison_id VARCHAR(128) NOT NULL,
    case_id VARCHAR(128) NOT NULL,
    property_id VARCHAR(128) NOT NULL,
    reservation_id VARCHAR(128) NOT NULL,
    problem_id VARCHAR(128),
    notice_id VARCHAR(128),
    kind VARCHAR(128) NOT NULL CHECK (kind IN ('wrong-room-notice', 'miss', 'false-alarm')),
    occurred_at DATETIME(6) NOT NULL,
    expected_result TEXT NOT NULL,
    observed_result TEXT NOT NULL,
    PRIMARY KEY (run_id, comparison_id, case_id),
    FOREIGN KEY (run_id, comparison_id) REFERENCES evaluation_comparison(run_id, comparison_id),
    FOREIGN KEY (run_id, property_id, reservation_id) REFERENCES evaluation_sample(run_id, property_id, reservation_id),
    FOREIGN KEY (run_id, property_id, reservation_id, problem_id) REFERENCES evaluation_problem(run_id, property_id, reservation_id, problem_id),
    CHECK (kind <> 'wrong-room-notice' OR notice_id IS NOT NULL),
    CHECK (kind <> 'miss' OR problem_id IS NOT NULL),
    CHECK (kind <> 'false-alarm' OR problem_id IS NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE mock_command_receipt (
    service VARCHAR(128) NOT NULL CHECK (service IN ('pms','housekeeping','access','messaging')),
    property_id VARCHAR(128) NOT NULL,
    operation_key VARCHAR(128) NOT NULL,
    request_json JSON NOT NULL,
    status VARCHAR(128) NOT NULL CHECK (status IN ('pending','succeeded','failed')),
    retryable BIGINT CHECK (retryable IN (0,1)),
    result_json JSON,
    last_attempt_no BIGINT NOT NULL DEFAULT 0 CHECK (last_attempt_no >= 0),
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (service, property_id, operation_key),
    CHECK ((status = 'failed') = (retryable IS NOT NULL)),
    CHECK (status <> 'succeeded' OR result_json IS NOT NULL),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE scheduled_property_check (
    property_id VARCHAR(128) NOT NULL,
    check_id VARCHAR(128) NOT NULL,
    local_date DATE NOT NULL,
    status VARCHAR(128) NOT NULL CHECK (status IN ('pending','succeeded','failed')),
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (property_id, check_id),
    FOREIGN KEY (property_id) REFERENCES property(property_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
CREATE INDEX batch_pending ON scheduled_property_check(status,updated_at,property_id,check_id);
