-- EDSA schema. Applied by Spring Boot on start-up (spring.sql.init.mode=always).

CREATE TABLE IF NOT EXISTS app_user (
    id            IDENTITY PRIMARY KEY,
    email         VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    display_name  VARCHAR(120) NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'ADMIN',
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- The imported faculty record this account belongs to, when it was provisioned from one.
    -- An id is stable where a name is not, so the mapping is by id and never by name.
    faculty_id    VARCHAR(40),
    -- A provisioned account holds no usable password until its owner sets one. Only the hash
    -- of the single-use activation secret is kept, so the secret cannot be read back out.
    activation_hash       VARCHAR(100),
    activation_expires_at TIMESTAMP
);

-- Added after the first release: applied to a database that already holds accounts.
ALTER TABLE app_user ADD COLUMN IF NOT EXISTS faculty_id VARCHAR(40);
ALTER TABLE app_user ADD COLUMN IF NOT EXISTS activation_hash VARCHAR(100);
ALTER TABLE app_user ADD COLUMN IF NOT EXISTS activation_expires_at TIMESTAMP;

-- One account per faculty record. Several accounts may have no faculty record at all.
ALTER TABLE app_user ADD CONSTRAINT IF NOT EXISTS uq_app_user_faculty_id UNIQUE (faculty_id);

-- Self-registration. A professor's own registration is PENDING and cannot sign in until an
-- administrator approves it (APPROVED) or turns it down (REJECTED). What the form claimed is kept
-- apart from faculty_id, which is only set, on approval, to the imported record it matched.
ALTER TABLE app_user ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'APPROVED';
ALTER TABLE app_user ADD COLUMN IF NOT EXISTS claimed_faculty_id VARCHAR(40);
ALTER TABLE app_user ADD COLUMN IF NOT EXISTS claimed_department VARCHAR(60);

-- Imported reference data. An import replaces these wholesale inside one transaction.
CREATE TABLE IF NOT EXISTS student (
    id         VARCHAR(40) PRIMARY KEY,
    name       VARCHAR(120) NOT NULL,
    email      VARCHAR(254),
    department VARCHAR(60)  NOT NULL,
    year_of_study INT,
    section    VARCHAR(20)
);

CREATE TABLE IF NOT EXISTS faculty (
    id         VARCHAR(40) PRIMARY KEY,
    name       VARCHAR(120) NOT NULL,
    email      VARCHAR(254),
    department VARCHAR(60)  NOT NULL,
    available  BOOLEAN      NOT NULL DEFAULT TRUE
);

-- Added with seniority: Professor (senior), Associate Professor or Assistant Professor (junior).
ALTER TABLE faculty ADD COLUMN IF NOT EXISTS post VARCHAR(40);

CREATE TABLE IF NOT EXISTS room (
    id        VARCHAR(40) PRIMARY KEY,
    name      VARCHAR(120) NOT NULL,
    building  VARCHAR(80)  NOT NULL,
    capacity  INT          NOT NULL,
    available BOOLEAN      NOT NULL DEFAULT TRUE
);

CREATE TABLE IF NOT EXISTS subject (
    code       VARCHAR(40) PRIMARY KEY,
    name       VARCHAR(160) NOT NULL,
    department VARCHAR(60)  NOT NULL,
    semester   INT
);

CREATE TABLE IF NOT EXISTS enrollment (
    student_id   VARCHAR(40) NOT NULL,
    subject_code VARCHAR(40) NOT NULL,
    PRIMARY KEY (student_id, subject_code)
);

CREATE TABLE IF NOT EXISTS exam (
    id               VARCHAR(40) PRIMARY KEY,
    subject_code     VARCHAR(40) NOT NULL,
    exam_date        DATE        NOT NULL,
    permitted_start  TIME,
    duration_minutes INT
);

-- Recorded absences, awaiting review or already decided. Kept here rather than in memory so a
-- request outlives a restart: a pending one is still pending tomorrow.
CREATE TABLE IF NOT EXISTS leave_request (
    id           IDENTITY PRIMARY KEY,
    faculty_id   VARCHAR(40)  NOT NULL,
    faculty_name VARCHAR(120) NOT NULL,
    absent_from  TIMESTAMP    NOT NULL,
    absent_to    TIMESTAMP    NOT NULL,
    reason       VARCHAR(300),
    status       VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    requested_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    confirm_by   TIMESTAMP    NOT NULL,
    decided_at   TIMESTAMP,
    -- Who took the decision, for the audit trail. Nothing in edsa.core reads this column.
    decided_by   VARCHAR(254),
    outcome      VARCHAR(600)
);

CREATE INDEX IF NOT EXISTS idx_leave_request_status ON leave_request (status);

-- Duty points: -1 for each duty an invigilator misses through a confirmed absence, +1 for each
-- duty covered for a colleague. Rows are only ever added, so the history explains every total,
-- and they outlive restarts, recomputes and new imports.
CREATE TABLE IF NOT EXISTS duty_point (
    id               IDENTITY PRIMARY KEY,
    faculty_id       VARCHAR(40)  NOT NULL,
    faculty_name     VARCHAR(120) NOT NULL,
    points           INT          NOT NULL,
    reason           VARCHAR(300) NOT NULL,
    leave_request_id BIGINT,
    recorded_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_duty_point_faculty ON duty_point (faculty_id);

-- Workload credits extend the points ledger: fractional amounts (1.5 for an emergency cover),
-- what kind of entry each row is (MISSED, EMERGENCY, VOLUNTARY, REDEEMED; null for rows written
-- before credits), whether an administrator has verified the duty was done (only VERIFIED rows
-- count), and the duty the row is for. One row per person per duty key, so the same duty can
-- never be credited twice.
ALTER TABLE duty_point ALTER COLUMN points SET DATA TYPE DECIMAL(6, 1);
ALTER TABLE duty_point ADD COLUMN IF NOT EXISTS kind VARCHAR(20);
ALTER TABLE duty_point ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'VERIFIED';
ALTER TABLE duty_point ADD COLUMN IF NOT EXISTS duty_key VARCHAR(200);
ALTER TABLE duty_point ADD COLUMN IF NOT EXISTS verified_by VARCHAR(254);
ALTER TABLE duty_point ADD CONSTRAINT IF NOT EXISTS uq_duty_point_duty UNIQUE (faculty_id, duty_key);

-- A request to turn verified credits into one leave credit. Approval records the redemption in
-- the ledger; it grants no institutional leave, which stays with the administrator and policy.
CREATE TABLE IF NOT EXISTS credit_redemption (
    id           IDENTITY PRIMARY KEY,
    faculty_id   VARCHAR(40)   NOT NULL,
    faculty_name VARCHAR(120)  NOT NULL,
    credits      DECIMAL(6, 1) NOT NULL,
    status       VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    requested_at TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_by   VARCHAR(254),
    decided_at   TIMESTAMP
);

-- A duty its holder offers to a colleague. A volunteer takes it, an administrator approves the
-- handover, and the volunteer's extra duty earns the voluntary credit once verified.
CREATE TABLE IF NOT EXISTS duty_offer (
    id              IDENTITY PRIMARY KEY,
    slot_id         VARCHAR(40)  NOT NULL,
    room_id         VARCHAR(40)  NOT NULL,
    duty            VARCHAR(200) NOT NULL,
    from_faculty_id VARCHAR(40)  NOT NULL,
    from_name       VARCHAR(120) NOT NULL,
    to_faculty_id   VARCHAR(40),
    to_name         VARCHAR(120),
    status          VARCHAR(20)  NOT NULL DEFAULT 'OPEN',
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_by      VARCHAR(254),
    decided_at      TIMESTAMP
);

-- Exam dates and start times chosen through the Exam timings page, one timetable per mode. An
-- APPROVED row is in force (the latest one per exam and mode wins); a PROPOSED one waits for a
-- senior professor or an administrator; a REJECTED one changed nothing. subject_code guards
-- against a later workbook that reuses an exam id for a different paper.
CREATE TABLE IF NOT EXISTS exam_timing (
    id           IDENTITY PRIMARY KEY,
    exam_id      VARCHAR(40)  NOT NULL,
    subject_code VARCHAR(40)  NOT NULL,
    mode         VARCHAR(10)  NOT NULL,
    exam_date    DATE         NOT NULL,
    start_time   TIME         NOT NULL,
    status       VARCHAR(20)  NOT NULL,
    requested_by VARCHAR(254) NOT NULL,
    requested_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_by   VARCHAR(254),
    decided_at   TIMESTAMP,
    note         VARCHAR(600)
);

CREATE INDEX IF NOT EXISTS idx_exam_timing_exam ON exam_timing (exam_id, mode, status);
