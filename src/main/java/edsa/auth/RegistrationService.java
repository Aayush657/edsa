package edsa.auth;

import edsa.core.Post;
import edsa.data.ExamDataRepository;
import edsa.data.FacultyContact;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Professors register themselves; an administrator approves or rejects each registration.
 *
 * <p>Nothing is created from the workbook: an imported faculty record only becomes an account
 * when its owner registers and an administrator approves them. Approval links the account to
 * the imported record the registration matches — by the faculty id it claimed, or failing that
 * by its email — so duties, workloads and leave are theirs from the first sign-in. A pending or
 * rejected registration cannot sign in.
 */
@Service
public class RegistrationService {

    /** A pending registration with the imported record it matches, and anything that disagrees. */
    public record Request(AppUser account, FacultyContact record, List<String> mismatches) {

        public boolean hasRecord() {
            return record != null;
        }

        /** Senior for an imported Professor, junior otherwise. The administrator may change it. */
        public String suggestedRole() {
            Post post = record == null ? null : Post.of(record.post());
            return post != null && post.isSenior() ? AppUser.SENIOR : AppUser.PROFESSOR;
        }
    }

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final ExamDataRepository records;

    public RegistrationService(UserRepository users, PasswordEncoder encoder, ExamDataRepository records) {
        this.users = users;
        this.encoder = encoder;
        this.records = records;
    }

    /**
     * Records a registration as pending. The password is hashed here and never stored as typed.
     *
     * @throws IllegalArgumentException with a message for the form when anything is wrong, or
     *                                  when the address or the faculty id is already taken
     */
    @Transactional
    public void register(String name, String email, String facultyId, String department,
                         String password, String confirmPassword) {
        String cleanName = required(name, "your full name", 120);
        String cleanId = required(facultyId, "your faculty id", 40).toUpperCase();
        String cleanDepartment = department == null || department.isBlank() ? null : department.trim();
        if (cleanDepartment != null && cleanDepartment.length() > 60) {
            throw new IllegalArgumentException("The department is longer than 60 characters");
        }
        if (!AccountService.isWellFormed(email)) {
            throw new IllegalArgumentException("Enter a valid institutional email address");
        }
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("The password must be at least 8 characters");
        }
        if (!password.equals(confirmPassword)) {
            throw new IllegalArgumentException("The two passwords do not match");
        }

        Optional<AppUser> existing = users.findByEmail(email);
        if (existing.isPresent() && !AppUser.REJECTED.equals(existing.get().status())) {
            throw new IllegalArgumentException(AppUser.PENDING.equals(existing.get().status())
                    ? "A registration for that address is already waiting for approval"
                    : "An account already exists for that address");
        }
        if (users.findByFacultyId(cleanId).isPresent()) {
            throw new IllegalArgumentException("Faculty id " + cleanId + " already has an account");
        }
        Optional<AppUser> otherClaim = users.pendingClaimOf(cleanId);
        if (otherClaim.isPresent() && !otherClaim.get().email().equalsIgnoreCase(email.trim())) {
            throw new IllegalArgumentException("A registration for faculty id " + cleanId
                    + " is already waiting for approval");
        }

        String hash = encoder.encode(password);
        try {
            if (existing.isPresent()) {
                users.reopenRegistration(existing.get().id(), hash, cleanName, cleanId, cleanDepartment);
            } else {
                users.createRegistration(email, hash, cleanName, cleanId, cleanDepartment);
            }
        } catch (DuplicateKeyException race) {
            throw new IllegalArgumentException("An account already exists for that address");
        }
    }

    /** Every registration waiting for a decision, oldest first, matched against the imported records. */
    public List<Request> pending() {
        List<FacultyContact> onRecord = records.facultyContacts();
        return users.withStatus(AppUser.PENDING).stream().map(account -> describe(account, onRecord)).toList();
    }

    /**
     * Approves a registration: links it to its imported faculty record, gives it a role, and
     * lets it sign in.
     *
     * @param role {@link AppUser#SENIOR} or {@link AppUser#PROFESSOR}; anything else means junior
     * @throws IllegalArgumentException when it is not pending, no imported record matches, or the
     *                                  record already has an account
     */
    @Transactional
    public Request approve(long id, String role) {
        AppUser account = users.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("There is no registration numbered " + id));
        if (!AppUser.PENDING.equals(account.status())) {
            throw new IllegalArgumentException("That registration has already been decided");
        }
        Request request = describe(account, records.facultyContacts());
        if (!request.hasRecord()) {
            throw new IllegalArgumentException("No imported faculty record matches " + account.displayName()
                    + " (" + account.claimedFacultyId() + "). Import the workbook that lists them first, "
                    + "or reject the registration.");
        }
        String facultyId = request.record().id();
        if (users.findByFacultyId(facultyId).isPresent()) {
            throw new IllegalArgumentException("Faculty record " + facultyId + " already has an account");
        }
        String granted = AppUser.SENIOR.equals(role) ? AppUser.SENIOR : AppUser.PROFESSOR;
        try {
            if (!users.approve(id, facultyId, granted)) {
                throw new IllegalArgumentException("That registration has already been decided");
            }
        } catch (DuplicateKeyException race) {
            throw new IllegalArgumentException("Faculty record " + facultyId + " already has an account");
        }
        return request;
    }

    /** @throws IllegalArgumentException when it is unknown or no longer pending */
    @Transactional
    public AppUser reject(long id) {
        AppUser account = users.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("There is no registration numbered " + id));
        if (!users.reject(id)) {
            throw new IllegalArgumentException("That registration has already been decided");
        }
        return account;
    }

    /** The imported record a registration matches: by its claimed id, else by its email. */
    static Request describe(AppUser account, List<FacultyContact> onRecord) {
        String claimed = account.claimedFacultyId() == null ? "" : account.claimedFacultyId();
        FacultyContact record = onRecord.stream().filter(contact -> contact.id().equalsIgnoreCase(claimed))
                .findFirst()
                .or(() -> onRecord.stream()
                        .filter(contact -> contact.hasEmail() && contact.email().equalsIgnoreCase(account.email()))
                        .findFirst())
                .orElse(null);
        List<String> mismatches = new ArrayList<>();
        if (record == null) {
            mismatches.add("No imported faculty record has id " + claimed + " or this email");
            return new Request(account, null, mismatches);
        }
        if (!record.id().equalsIgnoreCase(claimed)) {
            mismatches.add("Claimed id " + claimed + ", but the record with this email is " + record.id());
        }
        if (!normalised(record.name()).equals(normalised(account.displayName()))) {
            mismatches.add("Name on record: " + record.name());
        }
        if (record.hasEmail() && !record.email().equalsIgnoreCase(account.email())) {
            mismatches.add("Email on record: " + record.email());
        }
        if (account.claimedDepartment() != null && record.department() != null
                && !record.department().equalsIgnoreCase(account.claimedDepartment())) {
            mismatches.add("Department on record: " + record.department());
        }
        return new Request(account, record, mismatches);
    }

    private static String normalised(String name) {
        return name == null ? "" : name.replaceFirst("(?i)^(dr|prof)\\.?\\s+", "").trim().toLowerCase();
    }

    private static String required(String value, String what, int max) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Enter " + what);
        }
        if (value.trim().length() > max) {
            throw new IllegalArgumentException(Character.toUpperCase(what.charAt(0)) + what.substring(1)
                    + " is longer than " + max + " characters");
        }
        return value.trim();
    }
}
