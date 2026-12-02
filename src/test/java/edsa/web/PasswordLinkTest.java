package edsa.web;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edsa.auth.AccountService;
import edsa.auth.PasswordLinks;
import edsa.auth.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Passwords are chosen by their owners: through a one-time link, or by changing their own. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordLinkTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccountService accounts;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordLinks links;

    @Autowired
    private JdbcTemplate jdbc;

    private long professor;

    @BeforeEach
    void oneAdministratorAndOneProfessor() {
        jdbc.update("DELETE FROM app_user");
        accounts.register("boss@thapar.edu", "administrator-pass", "The Administrator", "ADMIN");
        accounts.register("prof@thapar.edu", "professor-pass", "Dr Prof", "PROFESSOR");
        professor = users.findByEmail("prof@thapar.edu").orElseThrow().id();
    }

    /** The token out of a link the Accounts page shows. */
    static String tokenOf(String link) {
        return link.substring(link.indexOf("token=") + "token=".length());
    }

    private ResultActions signIn(String email, String password) throws Exception {
        return mvc.perform(formLogin("/login").userParameter("email").user(email).password(password));
    }

    private ResultActions use(String token, String password) throws Exception {
        return mvc.perform(post("/set-password").with(csrf()).param("token", token)
                .param("password", password).param("confirmation", password));
    }

    @Test
    void aNewLinkStopsTheOldPasswordAndLetsTheOwnerChooseANewOne() throws Exception {
        String link = (String) mvc.perform(post("/users/" + professor + "/password-link").with(csrf())
                        .with(user("boss@thapar.edu").roles("ADMIN")))
                .andExpect(redirectedUrl("/users"))
                .andExpect(flash().attributeExists("link"))
                .andReturn().getFlashMap().get("link");
        signIn("prof@thapar.edu", "professor-pass").andExpect(redirectedUrl("/login?error"));

        mvc.perform(get("/set-password").param("token", tokenOf(link)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("prof@thapar.edu")));
        use(tokenOf(link), "brand-new-pass").andExpect(content().string(containsString("Your password is set")));

        signIn("prof@thapar.edu", "brand-new-pass").andExpect(redirectedUrl("/"));
    }

    @Test
    void aLinkWorksOnce() throws Exception {
        String token = links.issue(professor).token();
        use(token, "first-choice-pass");

        use(token, "second-choice-pass").andExpect(content().string(containsString("not valid")));
        signIn("prof@thapar.edu", "first-choice-pass").andExpect(redirectedUrl("/"));
    }

    @Test
    void anExpiredOrForgedLinkIsRefused() throws Exception {
        String token = links.issue(professor).token();
        jdbc.update("UPDATE app_user SET activation_expires_at = DATEADD('HOUR', -1, CURRENT_TIMESTAMP) WHERE id = ?",
                professor);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> links.use(token, "late-choice-pass",
                "late-choice-pass")).getMessage().contains("expired"));

        String fresh = links.issue(professor).token();
        String forged = fresh.substring(0, fresh.indexOf('.') + 1) + "not-the-secret";
        use(forged, "forged-choice-pass").andExpect(content().string(containsString("not valid")));
        use("", "forged-choice-pass").andExpect(content().string(containsString("not valid")));
    }

    @Test
    void theLinkPageIsOpenWithoutSigningInButOnlyTheOfficeIssuesLinks() throws Exception {
        mvc.perform(get("/set-password").param("token", "1.nothing")).andExpect(status().isOk())
                .andExpect(content().string(containsString("not valid")));
        mvc.perform(post("/users/" + professor + "/password-link").with(csrf())
                        .with(user("prof@thapar.edu").roles("PROFESSOR")))
                .andExpect(status().isForbidden());
    }

    @Test
    void aSignedInUserChangesTheirOwnPasswordOnlyWithTheCurrentOne() throws Exception {
        mvc.perform(post("/account/password").with(csrf()).with(user("prof@thapar.edu").roles("PROFESSOR"))
                        .param("current", "wrong-guess").param("password", "brand-new-pass")
                        .param("confirmation", "brand-new-pass"))
                .andExpect(flash().attribute("error", "Your current password is not right"));
        mvc.perform(post("/account/password").with(csrf()).with(user("prof@thapar.edu").roles("PROFESSOR"))
                        .param("current", "professor-pass").param("password", "short").param("confirmation", "short"))
                .andExpect(flash().attributeExists("error"));
        signIn("prof@thapar.edu", "professor-pass").andExpect(redirectedUrl("/"));

        mvc.perform(post("/account/password").with(csrf()).with(user("prof@thapar.edu").roles("PROFESSOR"))
                        .param("current", "professor-pass").param("password", "brand-new-pass")
                        .param("confirmation", "brand-new-pass"))
                .andExpect(redirectedUrl("/account/password"))
                .andExpect(flash().attributeExists("notice"));

        signIn("prof@thapar.edu", "brand-new-pass").andExpect(redirectedUrl("/"));
        signIn("prof@thapar.edu", "professor-pass").andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void thePasswordPageNeedsSigningIn() throws Exception {
        mvc.perform(get("/account/password")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/account/password").with(user("prof@thapar.edu").roles("PROFESSOR")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Current password")));
    }
}
