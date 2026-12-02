package edsa.data;

import edsa.core.CreditRules;
import edsa.core.DutyPoint;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The workload credit ledger and the requests to redeem it. Ledger rows are only ever added —
 * a correction is another row — so every total can be explained from the history beneath it.
 * A row counts once it is VERIFIED; a reward waits PENDING until an administrator verifies the
 * duty was done.
 */
@Repository
public class DutyPointRepository {

    /** One line of the history. */
    public record Entry(long id, String facultyId, String facultyName, BigDecimal points, String kind,
                        String status, String reason, Long leaveRequestId, LocalDateTime recordedAt,
                        LocalDateTime dutyEnds) {

        /** "+1.5", "−1": the amount with a real minus sign. */
        public String signed() {
            return CreditRules.signed(points);
        }

        public boolean isPending() {
            return "PENDING".equals(status);
        }

        /** Pending, and its duty is over, so an administrator can say whether it was done. */
        public boolean canVerifyAt(LocalDateTime now) {
            return isPending() && (dutyEnds == null || !dutyEnds.isAfter(now));
        }

        /** "2026-12-10 12:00", or empty for a line that is not a duty. */
        public String dutyEndsLabel() {
            return dutyEnds == null ? "" : dutyEnds.toLocalDate() + " " + dutyEnds.toLocalTime();
        }

        /** How the kind reads on a page; older rows written before credits have none. */
        public String kindLabel() {
            if (kind == null) {
                return points.signum() < 0 ? "Missed" : "Cover";
            }
            return switch (kind) {
                case "MISSED" -> "Missed";
                case "EMERGENCY" -> "Emergency cover";
                case "VOLUNTARY" -> "Extra duty";
                case "REDEEMED" -> "Redeemed";
                default -> kind;
            };
        }
    }

    /**
     * One teacher's running totals. {@code covered} and {@code missed} count verified duties;
     * {@code balance} is the verified credit total, {@code pending} what awaits verification.
     */
    public record Tally(String facultyName, int covered, int missed, BigDecimal balance, BigDecimal pending,
                        BigDecimal redeemed) {

        public static Tally empty(String facultyName) {
            return new Tally(facultyName, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
    }

    /** A request to turn credits into one leave credit. */
    public record Redemption(long id, String facultyId, String facultyName, BigDecimal credits, String status,
                             LocalDateTime requestedAt, String decidedBy) {

        public boolean isPending() {
            return "PENDING".equals(status);
        }

        public String creditsLabel() {
            return CreditRules.plain(credits);
        }
    }

    private static final String ENTRY_COLUMNS =
            "id, faculty_id, faculty_name, points, kind, status, reason, leave_request_id, recorded_at, duty_ends";

    private final JdbcTemplate jdbc;

    public DutyPointRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adds ledger rows. A row for a person and duty already on the ledger is skipped, so the same
     * duty is never credited twice however often this is called.
     *
     * @return how many rows were added
     */
    public int record(Long leaveRequestId, List<DutyPoint> points) {
        int added = 0;
        for (DutyPoint point : points) {
            added += jdbc.update("INSERT INTO duty_point (faculty_id, faculty_name, points, kind, status, duty_key, "
                            + "reason, leave_request_id, duty_ends) SELECT ?, ?, ?, ?, ?, ?, ?, ?, ? FROM (VALUES (1)) "
                            + "WHERE NOT EXISTS (SELECT 1 FROM duty_point WHERE faculty_id = ? AND duty_key = ?)",
                    point.facultyId(), point.facultyName(), point.points(), point.kind().name(),
                    point.needsVerification() ? "PENDING" : "VERIFIED", point.dutyKey(), point.reason(),
                    leaveRequestId, point.dutyEnds() == null ? null : Timestamp.valueOf(point.dutyEnds()),
                    point.facultyId(), point.dutyKey());
        }
        return added;
    }

    /** @return false when the row was not waiting for verification, or its duty is not over by {@code now} */
    public boolean verify(long entryId, String verifiedBy, LocalDateTime now) {
        return jdbc.update("UPDATE duty_point SET status = 'VERIFIED', verified_by = ? WHERE id = ? AND status = 'PENDING' "
                + "AND (duty_ends IS NULL OR duty_ends <= ?)", verifiedBy, entryId, Timestamp.valueOf(now)) == 1;
    }

    public Optional<Entry> entry(long id) {
        return jdbc.query("SELECT " + ENTRY_COLUMNS + " FROM duty_point WHERE id = ?", (rs, row) -> entry(rs), id)
                .stream().findFirst();
    }

    /** Totals per faculty id, for everybody who has a line on the ledger. */
    public Map<String, Tally> tallies() {
        Map<String, Tally> tallies = new LinkedHashMap<>();
        jdbc.query("SELECT faculty_id, MAX(faculty_name) AS faculty_name, "
                        + "SUM(CASE WHEN status = 'VERIFIED' AND points > 0 THEN 1 ELSE 0 END) AS covered, "
                        + "SUM(CASE WHEN status = 'VERIFIED' AND (kind = 'MISSED' OR (kind IS NULL AND points < 0)) "
                        + "THEN 1 ELSE 0 END) AS missed, "
                        + "COALESCE(SUM(CASE WHEN status = 'VERIFIED' THEN points END), 0) AS balance, "
                        + "COALESCE(SUM(CASE WHEN status = 'PENDING' THEN points END), 0) AS pending, "
                        + "COALESCE(SUM(CASE WHEN kind = 'REDEEMED' THEN -points END), 0) AS redeemed "
                        + "FROM duty_point GROUP BY faculty_id ORDER BY faculty_id",
                (java.sql.ResultSet rs) -> {
                    tallies.put(rs.getString("faculty_id"), new Tally(rs.getString("faculty_name"),
                            rs.getInt("covered"), rs.getInt("missed"), rs.getBigDecimal("balance"),
                            rs.getBigDecimal("pending"), rs.getBigDecimal("redeemed")));
                });
        return tallies;
    }

    public Tally tallyOf(String facultyId, String facultyName) {
        Tally tally = tallies().get(facultyId);
        return tally == null ? Tally.empty(facultyName) : tally;
    }

    /** Every entry, newest first. */
    public List<Entry> history() {
        return jdbc.query("SELECT " + ENTRY_COLUMNS + " FROM duty_point ORDER BY recorded_at DESC, id DESC",
                (rs, row) -> entry(rs));
    }

    /** One teacher's entries, newest first. */
    public List<Entry> historyOf(String facultyId) {
        return jdbc.query("SELECT " + ENTRY_COLUMNS + " FROM duty_point WHERE faculty_id = ? "
                + "ORDER BY recorded_at DESC, id DESC", (rs, row) -> entry(rs), facultyId);
    }

    private static Entry entry(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Entry(rs.getLong("id"), rs.getString("faculty_id"), rs.getString("faculty_name"),
                rs.getBigDecimal("points"), rs.getString("kind"), rs.getString("status"), rs.getString("reason"),
                rs.getObject("leave_request_id", Long.class), rs.getTimestamp("recorded_at").toLocalDateTime(),
                rs.getTimestamp("duty_ends") == null ? null : rs.getTimestamp("duty_ends").toLocalDateTime());
    }

    // ---- Redemptions ----

    public long requestRedemption(String facultyId, String facultyName, BigDecimal credits) {
        return GeneratedKeys.insert(jdbc, "INSERT INTO credit_redemption (faculty_id, faculty_name, credits) "
                + "VALUES (?, ?, ?)", facultyId, facultyName, credits);
    }

    /** Credits promised to requests nobody has decided yet, so they cannot be spent twice. */
    public BigDecimal heldFor(String facultyId) {
        BigDecimal held = jdbc.queryForObject("SELECT COALESCE(SUM(credits), 0) FROM credit_redemption "
                + "WHERE faculty_id = ? AND status = 'PENDING'", BigDecimal.class, facultyId);
        return held == null ? BigDecimal.ZERO : held;
    }

    public Optional<Redemption> redemption(long id) {
        try {
            return Optional.ofNullable(jdbc.queryForObject("SELECT * FROM credit_redemption WHERE id = ?",
                    (rs, row) -> redemption(rs), id));
        } catch (EmptyResultDataAccessException unknown) {
            return Optional.empty();
        }
    }

    public List<Redemption> redemptions() {
        return jdbc.query("SELECT * FROM credit_redemption ORDER BY requested_at DESC, id DESC", (rs, row) -> redemption(rs));
    }

    public List<Redemption> redemptionsOf(String facultyId) {
        return jdbc.query("SELECT * FROM credit_redemption WHERE faculty_id = ? ORDER BY requested_at DESC, id DESC",
                (rs, row) -> redemption(rs), facultyId);
    }

    /** @return false when it was no longer pending */
    public boolean decideRedemption(long id, boolean approved, String decidedBy) {
        return jdbc.update("UPDATE credit_redemption SET status = ?, decided_by = ?, decided_at = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND status = 'PENDING'", approved ? "APPROVED" : "REJECTED", decidedBy, id) == 1;
    }

    private static Redemption redemption(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Redemption(rs.getLong("id"), rs.getString("faculty_id"), rs.getString("faculty_name"),
                rs.getBigDecimal("credits"), rs.getString("status"),
                rs.getTimestamp("requested_at").toLocalDateTime(), rs.getString("decided_by"));
    }
}
