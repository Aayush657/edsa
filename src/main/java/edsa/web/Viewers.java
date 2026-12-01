package edsa.web;

import edsa.auth.AccountService;
import edsa.auth.AppUser;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Who is signed in, as the pages need to know it: their rank on the ladder (junior faculty,
 * senior faculty, administrator) and the faculty record their account is linked to.
 *
 * <p>The rank comes from the authorities Spring Security granted at sign-in, so it is the same
 * rank every {@code @PreAuthorize} rule checks. This only answers questions; each endpoint
 * enforces its own rule on the server.
 */
@Component
public class Viewers {

    /** The signed-in account. {@code facultyId} is null for an account with no faculty record. */
    public record Viewer(String email, boolean administrator, boolean senior, String facultyId) {

        /** Senior faculty and administrators: those who may approve and set Midsem and Endsem timings. */
        public boolean seniorOrAdmin() {
            return senior || administrator;
        }

        public boolean hasFacultyRecord() {
            return facultyId != null && !facultyId.isBlank();
        }
    }

    private final AccountService accounts;

    public Viewers(AccountService accounts) {
        this.accounts = accounts;
    }

    public Viewer of(Authentication authentication) {
        if (authentication == null) {
            return new Viewer(null, false, false, null);
        }
        boolean administrator = has(authentication, "ROLE_" + AppUser.ADMIN);
        boolean senior = has(authentication, "ROLE_" + AppUser.SENIOR);
        String facultyId = accounts.find(authentication.getName())
                .map(AppUser::facultyId)
                .filter(id -> !id.isBlank())
                .orElse(null);
        return new Viewer(authentication.getName(), administrator, senior, facultyId);
    }

    private static boolean has(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch(authority::equals);
    }
}
