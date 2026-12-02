package edsa.auth;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Creates accounts, hashing the password before it reaches the database. */
@Service
public class AccountService {

    /** Deliberately permissive but structural: a local part, an @, a dotted domain. */
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+$");

    private final UserRepository users;
    private final PasswordEncoder encoder;

    public AccountService(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        this.encoder = encoder;
    }

    public static boolean isWellFormed(String email) {
        return email != null && EMAIL.matcher(email.trim()).matches() && email.trim().length() <= 254;
    }

    /**
     * Registers an account. The password is hashed here and the plaintext is never stored.
     *
     * @throws IllegalArgumentException when the address is malformed, the password is too
     *                                  short, or the address is already registered
     */
    public void register(String email, String rawPassword, String displayName, String role) {
        if (!isWellFormed(email)) {
            throw new IllegalArgumentException("'" + email + "' is not a valid email address");
        }
        if (rawPassword == null || rawPassword.length() < 8) {
            throw new IllegalArgumentException("the password must be at least 8 characters");
        }
        if (users.findByEmail(email).isPresent()) {
            throw new IllegalArgumentException("an account already exists for that address");
        }
        String granted = AppUser.ADMIN.equals(role) || AppUser.SENIOR.equals(role) ? role : AppUser.PROFESSOR;
        users.create(email, encoder.encode(rawPassword), displayName, granted, true);
    }

    /**
     * Creates an account the office adds by hand, with a password nobody knows: its owner chooses
     * one through the link {@link PasswordLinks#issue} makes, so no temporary password exists.
     *
     * @throws IllegalArgumentException when the address is malformed or already registered
     */
    public AppUser createAwaitingPassword(String email, String displayName, String role) {
        if (!isWellFormed(email)) {
            throw new IllegalArgumentException("'" + email + "' is not a valid email address");
        }
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("enter their name");
        }
        if (users.findByEmail(email).isPresent()) {
            throw new IllegalArgumentException("an account already exists for that address");
        }
        String granted = AppUser.ADMIN.equals(role) || AppUser.SENIOR.equals(role) ? role : AppUser.PROFESSOR;
        byte[] unknown = new byte[32];
        new SecureRandom().nextBytes(unknown);
        users.create(email, encoder.encode(Base64.getEncoder().encodeToString(unknown)), displayName.trim(),
                granted, true);
        return users.findByEmail(email).orElseThrow();
    }

    /**
     * Changes the signed-in account's own password.
     *
     * @throws IllegalArgumentException when the current password is wrong or the new one not acceptable
     */
    public void changePassword(String email, String current, String password, String confirmation) {
        AppUser user = users.findByEmail(email).orElseThrow(() -> new IllegalArgumentException("no account for " + email));
        if (current == null || !encoder.matches(current, user.passwordHash())) {
            throw new IllegalArgumentException("Your current password is not right");
        }
        requireAcceptable(password, confirmation);
        users.setPassword(user.id(), encoder.encode(password));
    }

    /** The rule every chosen password follows. */
    static void requireAcceptable(String password, String confirmation) {
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("The password must be at least 8 characters");
        }
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            // BCrypt reads only the first 72 bytes; anything longer would be silently cut.
            throw new IllegalArgumentException("The password must be at most 72 characters");
        }
        if (!password.equals(confirmation)) {
            throw new IllegalArgumentException("The two passwords do not match");
        }
    }

    /** What {@link #provisionAdministrator} had to do. */
    public enum AdminOutcome {
        CREATED,
        PASSWORD_RESET
    }

    /**
     * Makes sure the configured administrator exists and can sign in.
     *
     * <p>Creating the first account only while the table is completely empty was too strict to
     * be useful: once any account existed — a professor who registered, say — there
     * was no way to add an administrator or to recover one whose password had been lost, and
     * with a database that survives restarts that would be permanent. So this creates the
     * account when it is missing and otherwise puts the existing one back in working order.
     *
     * <p>It stays entirely opt-in. Nothing calls it unless an email and a password were supplied
     * deliberately, there is no default password, and the documentation says to leave the
     * settings unset outside a development machine — because anybody who can set them could
     * take the administrator account over.
     *
     * @throws IllegalArgumentException when the address is malformed or the password too short
     */
    public AdminOutcome provisionAdministrator(String email, String rawPassword, String displayName) {
        if (!isWellFormed(email)) {
            throw new IllegalArgumentException("'" + email + "' is not a valid email address");
        }
        if (rawPassword == null || rawPassword.length() < 8) {
            throw new IllegalArgumentException("the password must be at least 8 characters");
        }
        if (users.findByEmail(email).isEmpty()) {
            users.create(email, encoder.encode(rawPassword), displayName, AppUser.ADMIN, true);
            return AdminOutcome.CREATED;
        }
        users.resetAdministrator(email, encoder.encode(rawPassword));
        return AdminOutcome.PASSWORD_RESET;
    }

    public Optional<AppUser> find(String email) {
        return users.findByEmail(email);
    }

    /** Every account that has been approved, whether switched on or off. */
    public List<AppUser> all() {
        return users.findAll().stream().filter(AppUser::isApproved).toList();
    }

    /**
     * Switches an account off, or back on.
     *
     * @throws IllegalArgumentException when it is the last active administrator, since nobody
     *                                  would be left who could switch it back
     */
    public void setActive(String email, boolean active) {
        AppUser user = users.findByEmail(email)
                .orElseThrow(() -> new IllegalArgumentException("no account for " + email));
        if (!user.isApproved()) {
            // Enabling a registration here would skip the approval that links it to its record.
            throw new IllegalArgumentException("approve or reject that registration instead");
        }
        if (!active && isLastActiveAdministrator(user)) {
            throw new IllegalArgumentException("this is the last active administrator");
        }
        users.setActive(user.email(), active);
    }

    private boolean isLastActiveAdministrator(AppUser user) {
        return user.active() && "ADMIN".equals(user.role())
                && users.findAll().stream()
                .filter(other -> other.active() && "ADMIN".equals(other.role()))
                .count() <= 1;
    }

    public long accountCount() {
        return users.count();
    }
}
