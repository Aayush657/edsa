package edsa.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edsa.auth.AccountService;
import edsa.auth.AppUser;
import edsa.auth.RegistrationService;
import edsa.auth.UserRepository;

import org.hamcrest.Matchers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Professors register themselves; only an administrator approves them, or creates accounts by hand. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserAdminTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccountService accounts;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private UserRepository users;

    @Autowired
    private RegistrationService registrations;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void startWithOneAdministrator() {
        jdbc.update("DELETE FROM app_user");
        jdbc.update("DELETE FROM faculty");
        accounts.register("boss@thapar.edu", "administrator-pass", "The Administrator", "ADMIN");
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void anAdministratorCanCreateAProfessorAccount() throws Exception {
        mvc.perform(post("/users").with(csrf())
                        .param("email", "professor@thapar.edu")
                        .param("displayName", "A Professor")
                        .param("password", "professor-pass")
                        .param("role", "PROFESSOR"))
                .andExpect(redirectedUrl("/users"));

        AppUser created = accounts.find("professor@thapar.edu").orElseThrow();
        assertEquals("PROFESSOR", created.role());
        assertTrue(created.active());
        assertTrue(encoder.matches("professor-pass", created.passwordHash()));
        assertFalse(created.passwordHash().contains("professor-pass"));
    }

    @Test
    @WithMockUser(username = "professor@thapar.edu", roles = "PROFESSOR")
    void aProfessorCannotReachTheAccountsPage() throws Exception {
        mvc.perform(get("/users")).andExpect(status().isForbidden());
        mvc.perform(post("/users").with(csrf())
                        .param("email", "sneaky@thapar.edu")
                        .param("displayName", "Sneaky")
                        .param("password", "sneaky-pass-1"))
                .andExpect(status().isForbidden());

        assertTrue(accounts.find("sneaky@thapar.edu").isEmpty());
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void anAccountCanBeDisabledAndEnabledAgain() throws Exception {
        accounts.register("professor@thapar.edu", "professor-pass", "A Professor", "PROFESSOR");

        mvc.perform(post("/users/active").with(csrf())
                .param("email", "professor@thapar.edu").param("active", "false"));
        assertFalse(accounts.find("professor@thapar.edu").orElseThrow().active());

        mvc.perform(post("/users/active").with(csrf())
                .param("email", "professor@thapar.edu").param("active", "true"));
        assertTrue(accounts.find("professor@thapar.edu").orElseThrow().active());
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void theLastAdministratorCannotLockEveryoneOut() throws Exception {
        mvc.perform(post("/users/active").with(csrf())
                .param("email", "boss@thapar.edu").param("active", "false"));

        assertTrue(accounts.find("boss@thapar.edu").orElseThrow().active(),
                "disabling the last administrator would leave nobody who could undo it");
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void aBadAddressOrShortPasswordIsRefusedWithAMessage() throws Exception {
        mvc.perform(post("/users").with(csrf())
                        .param("email", "not-an-email")
                        .param("displayName", "Nobody")
                        .param("password", "long-enough-pass"))
                .andExpect(redirectedUrl("/users"));
        assertTrue(accounts.find("not-an-email").isEmpty());

        mvc.perform(post("/users").with(csrf())
                        .param("email", "fine@thapar.edu")
                        .param("displayName", "Fine")
                        .param("password", "short"))
                .andExpect(redirectedUrl("/users"));
        assertTrue(accounts.find("fine@thapar.edu").isEmpty());
    }

    // Self-registration and approval

    private void importedFaculty(String id, String name, String email, String post) {
        jdbc.update("INSERT INTO faculty (id, name, email, department, available, post) "
                + "VALUES (?, ?, ?, 'CSE', TRUE, ?)", id, name, email, post);
    }

    private ResultActions register(String name, String email, String facultyId, String password) throws Exception {
        return mvc.perform(post("/register").with(csrf())
                .param("name", name).param("email", email).param("facultyId", facultyId)
                .param("department", "CSE").param("password", password).param("confirmPassword", password));
    }

    private ResultActions signIn(String email, String password) throws Exception {
        return mvc.perform(formLogin("/login").userParameter("email").user(email).password(password));
    }

    @Test
    void theRegistrationPageIsOpenToAnybody() throws Exception {
        mvc.perform(get("/register")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Faculty id")));
        mvc.perform(get("/login")).andExpect(content().string(Matchers.containsString("href=\"/register\"")));
    }

    @Test
    void aRegistrationIsStoredPendingWithAHashedPasswordAndCannotSignIn() throws Exception {
        register("Dr Ayaan Example", "ayaan@thapar.edu", "f01", "ayaan-password")
                .andExpect(redirectedUrl("/login?registered"));

        AppUser pending = users.findByEmail("ayaan@thapar.edu").orElseThrow();
        assertEquals(AppUser.PENDING, pending.status());
        assertEquals("F01", pending.claimedFacultyId());
        assertFalse(pending.active());
        assertTrue(encoder.matches("ayaan-password", pending.passwordHash()));
        assertFalse(pending.passwordHash().contains("ayaan-password"));
        signIn("ayaan@thapar.edu", "ayaan-password").andExpect(redirectedUrl("/login?error"));
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void theAdministratorSeesPendingRegistrationsMatchedAgainstTheImportedRecords() throws Exception {
        importedFaculty("F01", "Dr Ayaan Example", "ayaan@thapar.edu", "Professor");
        registrations.register("Dr Ayaan Example", "ayaan@thapar.edu", "F01", "CSE", "ayaan-password", "ayaan-password");
        registrations.register("Dr Unknown", "unknown@thapar.edu", "F99", null, "unknown-pass", "unknown-pass");

        mvc.perform(get("/users"))
                .andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Registration requests")))
                .andExpect(content().string(Matchers.containsString("Matches")))
                .andExpect(content().string(Matchers.containsString("No record")))
                .andExpect(content().string(Matchers.containsString("value=\"SENIOR\" selected")));
    }

    @Test
    void anApprovedRegistrationIsLinkedToItsFacultyRecordAndCanSignIn() throws Exception {
        importedFaculty("F01", "Dr Ayaan Example", "ayaan@thapar.edu", "Assistant Professor");
        register("Dr Ayaan Example", "ayaan@thapar.edu", "F01", "ayaan-password");
        long id = users.findByEmail("ayaan@thapar.edu").orElseThrow().id();

        mvc.perform(post("/users/registrations/" + id + "/approve").with(csrf()).param("role", "PROFESSOR")
                        .with(user("boss@thapar.edu").roles("ADMIN")))
                .andExpect(redirectedUrl("/users"));

        AppUser approved = users.findByEmail("ayaan@thapar.edu").orElseThrow();
        assertEquals(AppUser.APPROVED, approved.status());
        assertEquals("F01", approved.facultyId());
        assertEquals(AppUser.PROFESSOR, approved.role());
        assertTrue(approved.active());
        signIn("ayaan@thapar.edu", "ayaan-password").andExpect(redirectedUrl("/"));
    }

    @Test
    void aSeniorProfessorCanBeApprovedWithTheSeniorRole() {
        importedFaculty("F02", "Dr Meera Example", "meera@thapar.edu", "Professor");
        registrations.register("Dr Meera Example", "meera@thapar.edu", "F02", "CSE", "meera-password", "meera-password");
        long id = users.findByEmail("meera@thapar.edu").orElseThrow().id();

        registrations.approve(id, AppUser.SENIOR);

        assertEquals(AppUser.SENIOR, users.findByEmail("meera@thapar.edu").orElseThrow().role());
    }

    @Test
    void aRejectedRegistrationCannotSignIn() throws Exception {
        register("Dr Ayaan Example", "ayaan@thapar.edu", "F01", "ayaan-password");
        long id = users.findByEmail("ayaan@thapar.edu").orElseThrow().id();

        registrations.reject(id);

        assertEquals(AppUser.REJECTED, users.findByEmail("ayaan@thapar.edu").orElseThrow().status());
        signIn("ayaan@thapar.edu", "ayaan-password").andExpect(redirectedUrl("/login?error"));
        assertThrows(IllegalArgumentException.class, () -> registrations.approve(id, AppUser.PROFESSOR),
                "a decided registration cannot be decided again");
    }

    @Test
    void aRegistrationWithNoImportedRecordCannotBeApproved() {
        registrations.register("Dr Unknown", "unknown@thapar.edu", "F99", null, "unknown-pass", "unknown-pass");
        long id = users.findByEmail("unknown@thapar.edu").orElseThrow().id();

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> registrations.approve(id, AppUser.PROFESSOR));

        assertTrue(refused.getMessage().contains("No imported faculty record"), refused.getMessage());
        assertEquals(AppUser.PENDING, users.findById(id).orElseThrow().status());
    }

    @Test
    void duplicateRegistrationsAndDuplicateFacultyAccountsAreRefused() {
        importedFaculty("F01", "Dr Ayaan Example", "ayaan@thapar.edu", "Professor");
        registrations.register("Dr Ayaan Example", "ayaan@thapar.edu", "F01", null, "ayaan-password", "ayaan-password");

        assertThrows(IllegalArgumentException.class, () -> registrations.register("Dr Ayaan Example",
                "AYAAN@thapar.edu", "F01", null, "another-pass", "another-pass"), "same address twice");
        assertThrows(IllegalArgumentException.class, () -> registrations.register("Dr Impostor",
                "impostor@thapar.edu", "F01", null, "impostor-pass", "impostor-pass"), "same faculty id, still pending");

        registrations.approve(users.findByEmail("ayaan@thapar.edu").orElseThrow().id(), AppUser.PROFESSOR);

        assertThrows(IllegalArgumentException.class, () -> registrations.register("Dr Impostor",
                "impostor@thapar.edu", "F01", null, "impostor-pass", "impostor-pass"), "faculty id already has an account");
        assertThrows(IllegalArgumentException.class, () -> registrations.register("Dr Ayaan Example",
                "ayaan@thapar.edu", "F05", null, "ayaan-password", "ayaan-password"), "address already approved");
    }

    @Test
    void theFormRefusesABadAddressAShortPasswordOrPasswordsThatDoNotMatch() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> registrations.register("Name", "not-an-email", "F01",
                null, "long-enough", "long-enough"));
        assertThrows(IllegalArgumentException.class, () -> registrations.register("Name", "a@thapar.edu", "F01",
                null, "short", "short"));
        assertThrows(IllegalArgumentException.class, () -> registrations.register("Name", "a@thapar.edu", "F01",
                null, "long-enough", "different"));
        assertThrows(IllegalArgumentException.class, () -> registrations.register("Name", "a@thapar.edu", " ",
                null, "long-enough", "long-enough"));
        register("Name", "a@thapar.edu", "F01", "short")
                .andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("at least 8 characters")));
        assertTrue(users.findByEmail("a@thapar.edu").isEmpty());
    }

    @Test
    void aPendingRegistrationCannotBeSwitchedOnFromTheAccountsList() {
        registrations.register("Dr Ayaan Example", "ayaan@thapar.edu", "F01", null, "ayaan-password", "ayaan-password");

        assertThrows(IllegalArgumentException.class, () -> accounts.setActive("ayaan@thapar.edu", true));
        assertFalse(users.findByEmail("ayaan@thapar.edu").orElseThrow().active());
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu", roles = "PROFESSOR")
    void onlyAnAdministratorCanApproveOrRejectARegistration() throws Exception {
        registrations.register("Dr Ayaan Example", "ayaan@thapar.edu", "F01", null, "ayaan-password", "ayaan-password");
        long id = users.findByEmail("ayaan@thapar.edu").orElseThrow().id();

        mvc.perform(post("/users/registrations/" + id + "/approve").with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/users/registrations/" + id + "/reject").with(csrf())).andExpect(status().isForbidden());
        assertEquals(AppUser.PENDING, users.findById(id).orElseThrow().status());
    }
}
