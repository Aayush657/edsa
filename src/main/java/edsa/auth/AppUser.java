package edsa.auth;

/**
 * An account that may sign in once it is approved.
 *
 * <p>Only the hash of the password is ever held; the password itself is never stored, logged
 * or returned. Authentication is deliberately separate from exam allocation: nothing in
 * {@code edsa.core} knows accounts exist.
 *
 * <p>A professor registers themselves and starts {@link #PENDING}; only an administrator's
 * approval makes the account {@link #APPROVED}, links it to the imported faculty record it
 * claimed ({@code facultyId}), and lets it sign in. {@code claimedFacultyId} and
 * {@code claimedDepartment} are what the registration form said, kept for the administrator to
 * check against the imported records. The link is by faculty id and never by name, because an
 * id is stable across imports and two people may share a name.
 *
 * <p>Roles form a ladder: {@link #PROFESSOR} (junior faculty), {@link #SENIOR} (senior
 * professors and subject coordinators) and {@link #ADMIN} (the examination office).
 */
public record AppUser(long id, String email, String passwordHash, String displayName,
                      String role, boolean active, String facultyId,
                      String status, String claimedFacultyId, String claimedDepartment) {

    public static final String PROFESSOR = "PROFESSOR";
    public static final String SENIOR = "SENIOR";
    public static final String ADMIN = "ADMIN";

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    public boolean isAdministrator() {
        return ADMIN.equals(role);
    }

    public boolean isApproved() {
        return APPROVED.equals(status);
    }

    /** True when this account belongs to a row of the Faculty worksheet. */
    public boolean isLinkedToFaculty() {
        return facultyId != null && !facultyId.isBlank();
    }

    /** How the role reads on a page. */
    public String roleLabel() {
        return switch (role) {
            case ADMIN -> "Administrator";
            case SENIOR -> "Senior faculty";
            default -> "Junior faculty";
        };
    }
}
