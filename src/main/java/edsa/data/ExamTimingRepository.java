package edsa.data;

import edsa.core.ExamMode;
import edsa.core.ExamTiming;

import java.sql.Date;
import java.sql.Time;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Exam timings set or proposed through the Exam timings page. APPROVED rows are in force, the
 * most recently decided one per exam and mode winning; PROPOSED rows wait for a senior.
 */
@Repository
public class ExamTimingRepository {

    public record Entry(long id, ExamTiming timing, String status, String requestedBy, LocalDateTime requestedAt,
                        String decidedBy, String note) {

        public boolean isProposed() {
            return "PROPOSED".equals(status);
        }
    }

    private static final RowMapper<Entry> MAPPER = (rs, row) -> new Entry(rs.getLong("id"),
            new ExamTiming(rs.getString("exam_id"), rs.getString("subject_code"), ExamMode.valueOf(rs.getString("mode")),
                    rs.getDate("exam_date").toLocalDate(), rs.getTime("start_time").toLocalTime()),
            rs.getString("status"), rs.getString("requested_by"), rs.getTimestamp("requested_at").toLocalDateTime(),
            rs.getString("decided_by"), rs.getString("note"));

    private final JdbcTemplate jdbc;

    public ExamTimingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores a timing that takes effect at once. */
    public long setInForce(ExamTiming timing, String by, String note) {
        return insert(timing, "APPROVED", by, by, note);
    }

    /** Stores a proposal and returns its number. */
    public long propose(ExamTiming timing, String by, String note) {
        return insert(timing, "PROPOSED", by, null, note);
    }

    private long insert(ExamTiming timing, String status, String requestedBy, String decidedBy, String note) {
        return GeneratedKeys.insert(jdbc, "INSERT INTO exam_timing (exam_id, subject_code, mode, exam_date, start_time, "
                        + "status, requested_by, decided_by, decided_at, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                timing.examId(), timing.subjectCode(), timing.mode().name(), Date.valueOf(timing.date()),
                Time.valueOf(timing.start()), status, requestedBy, decidedBy,
                decidedBy == null ? null : java.sql.Timestamp.valueOf(LocalDateTime.now()), note);
    }

    /** The timings in force for a mode, oldest decision first, so later ones override earlier ones. */
    public List<ExamTiming> inForce(ExamMode mode) {
        return jdbc.query("SELECT * FROM exam_timing WHERE status = 'APPROVED' AND mode = ? ORDER BY decided_at, id",
                MAPPER, mode.name()).stream().map(Entry::timing).toList();
    }

    public List<Entry> proposals() {
        return jdbc.query("SELECT * FROM exam_timing WHERE status = 'PROPOSED' ORDER BY requested_at, id", MAPPER);
    }

    /** The most recent entries of every status, newest first. */
    public List<Entry> recent(int limit) {
        return jdbc.query("SELECT * FROM exam_timing ORDER BY requested_at DESC, id DESC LIMIT ?", MAPPER, limit);
    }

    public Optional<Entry> find(long id) {
        try {
            return Optional.ofNullable(jdbc.queryForObject("SELECT * FROM exam_timing WHERE id = ?", MAPPER, id));
        } catch (EmptyResultDataAccessException unknown) {
            return Optional.empty();
        }
    }

    /** @return false when it was no longer a proposal */
    public boolean decide(long id, boolean approved, String decidedBy, String note) {
        return jdbc.update("UPDATE exam_timing SET status = ?, decided_by = ?, decided_at = CURRENT_TIMESTAMP, "
                        + "note = COALESCE(?, note) WHERE id = ? AND status = 'PROPOSED'",
                approved ? "APPROVED" : "REJECTED", decidedBy, note, id) == 1;
    }
}
