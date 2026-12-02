package edsa.data;

import edsa.core.ExamMode;
import edsa.core.ExamTiming;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Exam timings the examination office set on the Exam timings page. The most recent one per exam
 * and mode is in force. Rows with another status were proposals from an earlier version, when
 * faculty could suggest times; they are ignored.
 */
@Repository
public class ExamTimingRepository {

    public record Entry(long id, ExamTiming timing, String requestedBy, LocalDateTime requestedAt) {
    }

    private static final RowMapper<Entry> MAPPER = (rs, row) -> new Entry(rs.getLong("id"),
            new ExamTiming(rs.getString("exam_id"), rs.getString("subject_code"), ExamMode.valueOf(rs.getString("mode")),
                    rs.getDate("exam_date").toLocalDate(), rs.getTime("start_time").toLocalTime()),
            rs.getString("requested_by"), rs.getTimestamp("requested_at").toLocalDateTime());

    private final JdbcTemplate jdbc;

    public ExamTimingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores a timing that takes effect at once. */
    public long setInForce(ExamTiming timing, String by) {
        return GeneratedKeys.insert(jdbc, "INSERT INTO exam_timing (exam_id, subject_code, mode, exam_date, start_time, "
                        + "status, requested_by, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, 'APPROVED', ?, ?, ?)",
                timing.examId(), timing.subjectCode(), timing.mode().name(), Date.valueOf(timing.date()),
                Time.valueOf(timing.start()), by, by, Timestamp.valueOf(LocalDateTime.now()));
    }

    /** The timings in force for a mode, oldest first, so later ones override earlier ones. */
    public List<ExamTiming> inForce(ExamMode mode) {
        return jdbc.query("SELECT * FROM exam_timing WHERE status = 'APPROVED' AND mode = ? ORDER BY decided_at, id",
                MAPPER, mode.name()).stream().map(Entry::timing).toList();
    }

    /** The most recent timings set, newest first. */
    public List<Entry> recent(int limit) {
        return jdbc.query("SELECT * FROM exam_timing WHERE status = 'APPROVED' ORDER BY requested_at DESC, id DESC LIMIT ?",
                MAPPER, limit);
    }
}
