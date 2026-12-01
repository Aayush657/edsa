package edsa.data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Duties offered to colleagues: OPEN until a volunteer takes one (TAKEN), then APPROVED or
 * REJECTED by an administrator. Every change is a conditional update, so the second of two
 * people acting at once is told the offer has moved on.
 */
@Repository
public class DutyOfferRepository {

    public record Offer(long id, String slotId, String roomId, String duty, String fromFacultyId, String fromName,
                        String toFacultyId, String toName, String status, LocalDateTime createdAt) {

        public boolean isOpen() {
            return "OPEN".equals(status);
        }

        public boolean isTaken() {
            return "TAKEN".equals(status);
        }
    }

    private static final RowMapper<Offer> MAPPER = (rs, row) -> new Offer(rs.getLong("id"), rs.getString("slot_id"),
            rs.getString("room_id"), rs.getString("duty"), rs.getString("from_faculty_id"), rs.getString("from_name"),
            rs.getString("to_faculty_id"), rs.getString("to_name"), rs.getString("status"),
            rs.getTimestamp("created_at").toLocalDateTime());

    private final JdbcTemplate jdbc;

    public DutyOfferRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when this duty is already offered and not yet decided. */
    public boolean isOffered(String slotId, String roomId, String fromFacultyId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM duty_offer WHERE slot_id = ? AND room_id = ? "
                + "AND from_faculty_id = ? AND status IN ('OPEN', 'TAKEN')", Integer.class, slotId, roomId, fromFacultyId);
        return count != null && count > 0;
    }

    public long offer(String slotId, String roomId, String duty, String fromFacultyId, String fromName) {
        return GeneratedKeys.insert(jdbc, "INSERT INTO duty_offer (slot_id, room_id, duty, from_faculty_id, from_name) "
                + "VALUES (?, ?, ?, ?, ?)", slotId, roomId, duty, fromFacultyId, fromName);
    }

    public Optional<Offer> find(long id) {
        try {
            return Optional.ofNullable(jdbc.queryForObject("SELECT * FROM duty_offer WHERE id = ?", MAPPER, id));
        } catch (EmptyResultDataAccessException unknown) {
            return Optional.empty();
        }
    }

    /** Offers still open or awaiting approval, oldest first. */
    public List<Offer> undecided() {
        return jdbc.query("SELECT * FROM duty_offer WHERE status IN ('OPEN', 'TAKEN') ORDER BY created_at, id", MAPPER);
    }

    /** @return false when it was no longer open */
    public boolean take(long id, String toFacultyId, String toName) {
        return jdbc.update("UPDATE duty_offer SET status = 'TAKEN', to_faculty_id = ?, to_name = ? "
                + "WHERE id = ? AND status = 'OPEN'", toFacultyId, toName, id) == 1;
    }

    /** @return false when it was not waiting for a decision */
    public boolean decide(long id, boolean approved, String decidedBy) {
        return jdbc.update("UPDATE duty_offer SET status = ?, decided_by = ?, decided_at = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND status = 'TAKEN'", approved ? "APPROVED" : "REJECTED", decidedBy, id) == 1;
    }

    /** The holder or an administrator withdraws an offer nobody has taken yet. */
    public boolean withdraw(long id, String decidedBy) {
        return jdbc.update("UPDATE duty_offer SET status = 'WITHDRAWN', decided_by = ?, decided_at = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND status = 'OPEN'", decidedBy, id) == 1;
    }
}
