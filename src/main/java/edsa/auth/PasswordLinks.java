package edsa.auth;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One-time links that let the owner of an account choose its password.
 *
 * <p>An approved registration, an account the office creates, and a password reset all end the
 * same way: the account's password is replaced with one nobody knows, and the office sends a
 * link to the address on record. Whoever opens it chooses the password, so an account is only
 * ever usable by somebody who can read that mailbox — a stranger who registered with a
 * colleague's faculty id and email gets nothing, and a temporary password never exists.
 *
 * <p>The link is {@code <account id>.<256-bit random secret>}; only a hash of the secret is
 * stored, it works once, and it expires.
 *
 * <p>shortcut: the office sends each link by hand (the Accounts page offers a mail button);
 * add spring-boot-starter-mail and send it from {@link #issue} once there is a mail server.
 */
@Service
public class PasswordLinks {

    /** A link just issued. The token is shown to the office once and never stored. */
    public record Issued(AppUser account, String token, LocalDateTime expiresAt) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int SECRET_BYTES = 32;

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AccountProperties properties;

    public PasswordLinks(UserRepository users, PasswordEncoder encoder, AccountProperties properties) {
        this.users = users;
        this.encoder = encoder;
        this.properties = properties;
    }

    /**
     * Issues a new link for an approved account, replacing any earlier one. The current password
     * stops working at once.
     *
     * @throws IllegalArgumentException when the account is unknown or not approved
     */
    @Transactional
    public Issued issue(long accountId) {
        AppUser account = users.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("There is no account numbered " + accountId));
        if (!account.isApproved()) {
            throw new IllegalArgumentException("Approve or reject that registration first");
        }
        String secret = randomSecret();
        LocalDateTime expiresAt = LocalDateTime.now().plusHours(properties.getLinkValidHours())
                .truncatedTo(ChronoUnit.MINUTES);
        users.setLink(accountId, encoder.encode(randomSecret()), encoder.encode(secret), expiresAt);
        return new Issued(account, accountId + "." + secret, expiresAt);
    }

    /** The account a link is for, when the link can still be used. */
    public Optional<UserRepository.PendingLink> holderOf(String token) {
        try {
            return Optional.of(verify(token));
        } catch (IllegalArgumentException unusable) {
            return Optional.empty();
        }
    }

    /**
     * Sets the password through a link and uses the link up.
     *
     * @return the account's email, to sign in with
     * @throws IllegalArgumentException when the link is not usable or the password is not acceptable
     */
    @Transactional
    public String use(String token, String password, String confirmation) {
        UserRepository.PendingLink link = verify(token);
        AccountService.requireAcceptable(password, confirmation);
        if (!users.useLink(link.id(), encoder.encode(password))) {
            throw new IllegalArgumentException("That link has already been used");
        }
        return link.email();
    }

    /** When each outstanding link expires, by account id. */
    public Map<Long, LocalDateTime> outstanding() {
        return users.linkExpiries();
    }

    private UserRepository.PendingLink verify(String token) {
        IllegalArgumentException refused = new IllegalArgumentException("That link is not valid");
        if (token == null || token.isBlank()) {
            throw refused;
        }
        int separator = token.indexOf('.');
        if (separator <= 0 || separator == token.length() - 1) {
            throw refused;
        }
        long accountId;
        try {
            accountId = Long.parseLong(token.substring(0, separator));
        } catch (NumberFormatException notANumber) {
            throw refused;
        }
        UserRepository.PendingLink link = users.link(accountId).orElseThrow(() -> refused);
        if (!encoder.matches(token.substring(separator + 1), link.hash())) {
            throw refused;
        }
        if (link.expiresAt().isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("That link expired on " + link.expiresAt().toLocalDate()
                    + ". Ask the examination office for a new one.");
        }
        return link;
    }

    private static String randomSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
