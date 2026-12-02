package edsa.auth;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Accounts, stored in the application database through plain JDBC. */
@Repository
public class UserRepository {

    /** An outstanding password link: the hash of its secret, and when it stops working. */
    public record PendingLink(long id, String email, String displayName, String hash, LocalDateTime expiresAt) {
    }

    private static final String COLUMNS = "id, email, password_hash, display_name, role, active, faculty_id, "
            + "status, claimed_faculty_id, claimed_department";

    private static final RowMapper<AppUser> MAPPER = (rs, row) -> new AppUser(
            rs.getLong("id"),
            rs.getString("email"),
            rs.getString("password_hash"),
            rs.getString("display_name"),
            rs.getString("role"),
            rs.getBoolean("active"),
            rs.getString("faculty_id"),
            rs.getString("status"),
            rs.getString("claimed_faculty_id"),
            rs.getString("claimed_department"));

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Looks an account up by email, case-insensitively, as addresses are not case sensitive. */
    public Optional<AppUser> findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return first("SELECT " + COLUMNS + " FROM app_user WHERE LOWER(email) = ?", email.trim().toLowerCase());
    }

    public Optional<AppUser> findById(long id) {
        return first("SELECT " + COLUMNS + " FROM app_user WHERE id = ?", id);
    }

    /** The approved account linked to a faculty record. */
    public Optional<AppUser> findByFacultyId(String facultyId) {
        if (facultyId == null || facultyId.isBlank()) {
            return Optional.empty();
        }
        return first("SELECT " + COLUMNS + " FROM app_user WHERE faculty_id = ?", facultyId.trim());
    }

    /** A registration still waiting for a decision that claims this faculty id. */
    public Optional<AppUser> pendingClaimOf(String facultyId) {
        return first("SELECT " + COLUMNS + " FROM app_user WHERE status = 'PENDING' AND UPPER(claimed_faculty_id) = ?",
                facultyId.trim().toUpperCase());
    }

    private Optional<AppUser> first(String sql, Object argument) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(sql, MAPPER, argument));
        } catch (EmptyResultDataAccessException unknown) {
            return Optional.empty();
        }
    }

    public List<AppUser> findAll() {
        return jdbc.query("SELECT " + COLUMNS + " FROM app_user ORDER BY email", MAPPER);
    }

    public List<AppUser> withStatus(String status) {
        return jdbc.query("SELECT " + COLUMNS + " FROM app_user WHERE status = ? ORDER BY created_at, id",
                MAPPER, status);
    }

    public long count() {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM app_user", Long.class);
        return count == null ? 0 : count;
    }

    /**
     * Creates an approved account from an already-hashed password.
     *
     * @throws DuplicateKeyException when the address is taken
     */
    public void create(String email, String passwordHash, String displayName, String role, boolean active) {
        jdbc.update("INSERT INTO app_user (email, password_hash, display_name, role, active, status) "
                        + "VALUES (?, ?, ?, ?, ?, 'APPROVED')",
                email.trim().toLowerCase(), passwordHash, displayName, role, active);
    }

    /**
     * Stores a self-registration: switched off and pending until an administrator decides.
     *
     * @throws DuplicateKeyException when the address is taken
     */
    public void createRegistration(String email, String passwordHash, String displayName,
                                   String claimedFacultyId, String claimedDepartment) {
        jdbc.update("INSERT INTO app_user (email, password_hash, display_name, role, active, status, "
                        + "claimed_faculty_id, claimed_department) VALUES (?, ?, ?, 'PROFESSOR', FALSE, 'PENDING', ?, ?)",
                email.trim().toLowerCase(), passwordHash, displayName, claimedFacultyId, claimedDepartment);
    }

    /** Puts a rejected registration back in the queue with the details given this time. */
    public boolean reopenRegistration(long id, String passwordHash, String displayName,
                                      String claimedFacultyId, String claimedDepartment) {
        return jdbc.update("UPDATE app_user SET password_hash = ?, display_name = ?, claimed_faculty_id = ?, "
                        + "claimed_department = ?, status = 'PENDING', active = FALSE, role = 'PROFESSOR' "
                        + "WHERE id = ? AND status = 'REJECTED'",
                passwordHash, displayName, claimedFacultyId, claimedDepartment, id) == 1;
    }

    /**
     * Approves a pending registration, linking it to its faculty record and enabling it.
     *
     * @return false when it was no longer pending
     * @throws DuplicateKeyException when another account is already linked to that record
     */
    public boolean approve(long id, String facultyId, String role) {
        return jdbc.update("UPDATE app_user SET status = 'APPROVED', active = TRUE, faculty_id = ?, role = ? "
                + "WHERE id = ? AND status = 'PENDING'", facultyId, role, id) == 1;
    }

    /** Links an account that has no faculty record yet. @return false when it already had one */
    public boolean linkFaculty(long id, String facultyId) {
        return jdbc.update("UPDATE app_user SET faculty_id = ? WHERE id = ? AND faculty_id IS NULL", facultyId, id) == 1;
    }

    /** @return false when it was no longer pending */
    public boolean reject(long id) {
        return jdbc.update("UPDATE app_user SET status = 'REJECTED', active = FALSE "
                + "WHERE id = ? AND status = 'PENDING'", id) == 1;
    }

    /**
     * Puts the configured administrator back in working order: a known password, enabled,
     * approved and holding the administrator role.
     */
    public void resetAdministrator(String email, String passwordHash) {
        jdbc.update("UPDATE app_user SET password_hash = ?, active = TRUE, role = ?, status = 'APPROVED', "
                        + "activation_hash = NULL, activation_expires_at = NULL WHERE LOWER(email) = ?",
                passwordHash, AppUser.ADMIN, email.trim().toLowerCase());
    }

    /**
     * Replaces the password with one nobody knows and stores a password link's hash, so only
     * whoever opens the link can choose the next password.
     */
    public void setLink(long id, String unusablePasswordHash, String linkHash, LocalDateTime expiresAt) {
        jdbc.update("UPDATE app_user SET password_hash = ?, activation_hash = ?, activation_expires_at = ? WHERE id = ?",
                unusablePasswordHash, linkHash, Timestamp.valueOf(expiresAt), id);
    }

    public Optional<PendingLink> link(long id) {
        return jdbc.query("SELECT id, email, display_name, activation_hash, activation_expires_at FROM app_user "
                        + "WHERE id = ? AND activation_hash IS NOT NULL",
                (rs, row) -> new PendingLink(rs.getLong("id"), rs.getString("email"), rs.getString("display_name"),
                        rs.getString("activation_hash"), rs.getTimestamp("activation_expires_at").toLocalDateTime()),
                id).stream().findFirst();
    }

    /** Sets the password chosen through a link and clears the link, so it works once. */
    public boolean useLink(long id, String passwordHash) {
        return jdbc.update("UPDATE app_user SET password_hash = ?, activation_hash = NULL, activation_expires_at = NULL "
                + "WHERE id = ? AND activation_hash IS NOT NULL", passwordHash, id) == 1;
    }

    /** When each outstanding link expires, by account id. */
    public Map<Long, LocalDateTime> linkExpiries() {
        Map<Long, LocalDateTime> expiries = new HashMap<>();
        jdbc.query("SELECT id, activation_expires_at FROM app_user WHERE activation_hash IS NOT NULL",
                (java.sql.ResultSet rs) -> {
                    expiries.put(rs.getLong("id"), rs.getTimestamp("activation_expires_at").toLocalDateTime());
                });
        return expiries;
    }

    /** A password its owner changed while signed in; any outstanding link stops working. */
    public void setPassword(long id, String passwordHash) {
        jdbc.update("UPDATE app_user SET password_hash = ?, activation_hash = NULL, activation_expires_at = NULL "
                + "WHERE id = ?", passwordHash, id);
    }

    /** Switches an account on or off without deleting it, so its history is kept. */
    public void setActive(String email, boolean active) {
        jdbc.update("UPDATE app_user SET active = ? WHERE LOWER(email) = ?", active, email.trim().toLowerCase());
    }
}
