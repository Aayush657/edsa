package edsa.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edsa.core.Assignment;
import edsa.core.LeaveRequest;
import edsa.core.LeaveStatus;
import edsa.data.LeaveRequestRepository;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Sick leave through the page: recorded, reviewed, and only then acted on.
 *
 * <p>The point of every test here is that the duty roster moves at exactly one moment — when
 * an administrator confirms — and at no other.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DisruptionPageTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Workspace workspace;

    @Autowired
    private LeaveRequestRepository requests;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void loadAPlanAndForgetEveryRequest() {
        jdbc.update("DELETE FROM leave_request");
        workspace.setData(edsa.data.SampleData.load());
    }

    private String someoneOnDuty() {
        return workspace.result().plan().duties().all().get(0).facultyId();
    }

    private LocalDate firstExamDay() {
        return workspace.result().plan().schedule().get(0).getDate();
    }

    private List<String> dutiesOf(String facultyId) {
        return workspace.result().plan().duties().forFaculty(facultyId).stream()
                .map(Assignment::slotId).sorted().toList();
    }

    /**
     * Records an absence for the whole session and returns the stored request.
     *
     * <p>Recorded as the examination office, which is the only role that may record an absence
     * for somebody else. Whose absence an account may record is covered on its own in
     * {@link LeaveIdentityTest}; these tests are about what happens to it afterwards.
     */
    private LeaveRequest recordWholeSession(String facultyId) throws Exception {
        mvc.perform(post("/disruption/leave").with(csrf())
                        .with(user("boss@thapar.edu").roles("ADMIN"))
                        .param("facultyId", facultyId)
                        .param("wholeSession", "yes")
                        .param("reason", "Reported sick"))
                .andExpect(redirectedUrl("/disruption"));
        return requests.all().get(0);
    }

    // ── The page ──────────────────────────────────────────────────────────────────────────

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void theOfficeSeesEveryInvigilatorWithTheirDutyCount() throws Exception {
        mvc.perform(get("/disruption"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Disruption")))
                .andExpect(content().string(containsString("duties")))
                .andExpect(content().string(containsString("Report an absence")));
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu")
    void aProfessorIsNotOfferedTheWholeRosterToChooseFrom() throws Exception {
        mvc.perform(get("/disruption"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Report an absence")))
                // The field that picks somebody else must not be on their page at all.
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        containsString("name=\"facultyId\""))));
    }

    // ── Recording changes nothing ─────────────────────────────────────────────────────────

    @Test
    @WithMockUser(username = "prof@thapar.edu")
    void recordingAnAbsenceLeavesTheRosterUntouched() throws Exception {
        String away = someoneOnDuty();
        List<String> before = dutiesOf(away);

        LeaveRequest recorded = recordWholeSession(away);

        assertEquals(LeaveStatus.PENDING, recorded.status());
        assertEquals(before, dutiesOf(away), "a pending request moves no duty");
        assertTrue(workspace.changes().isEmpty(), "and nothing was repaired");
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void aPendingRequestIsShownAsAwaitingConfirmation() throws Exception {
        recordWholeSession(someoneOnDuty());

        mvc.perform(get("/disruption"))
                .andExpect(content().string(containsString("Leave requests")))
                .andExpect(content().string(containsString("Pending")));
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu")
    void aProfessorDoesNotSeeAColleaguesLeaveRequest() throws Exception {
        recordWholeSession(someoneOnDuty());

        mvc.perform(get("/disruption"))
                .andExpect(content().string(not(containsString("Leave requests"))));
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu")
    void aPendingRequestSurvivesBeingReadBackFromTheDatabase() throws Exception {
        LeaveRequest recorded = recordWholeSession(someoneOnDuty());

        LeaveRequest reloaded = requests.find(recorded.id()).orElseThrow();

        assertEquals(LeaveStatus.PENDING, reloaded.status());
        assertEquals(recorded.facultyId(), reloaded.facultyId());
        assertEquals("Reported sick", reloaded.reason());
        assertTrue(reloaded.window().isWholeSession());
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void anAbsenceForAnUnknownInvigilatorIsRefused() throws Exception {
        mvc.perform(post("/disruption/leave").with(csrf())
                        .param("facultyId", "NOBODY").param("wholeSession", "yes"))
                .andExpect(redirectedUrl("/disruption"));

        assertTrue(requests.all().isEmpty(), "nothing was recorded");
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void anAbsenceWithNoPeriodIsRefused() throws Exception {
        mvc.perform(post("/disruption/leave").with(csrf()).param("facultyId", someoneOnDuty()))
                .andExpect(redirectedUrl("/disruption"));

        assertTrue(requests.all().isEmpty());
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void anUnparseableAbsencePeriodIsRefused() throws Exception {
        mvc.perform(post("/disruption/leave").with(csrf())
                        .param("facultyId", someoneOnDuty())
                        .param("from", "16-11-2026").param("to", "16-11-2026"))
                .andExpect(redirectedUrl("/disruption"));

        assertTrue(requests.all().isEmpty());
    }

    // ── Rejecting changes nothing ─────────────────────────────────────────────────────────

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void rejectingARequestLeavesTheRosterUntouched() throws Exception {
        String away = someoneOnDuty();
        List<String> before = dutiesOf(away);
        LeaveRequest recorded = recordWholeSession(away);

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/reject").with(csrf()))
                .andExpect(redirectedUrl("/disruption"));

        assertEquals(LeaveStatus.REJECTED, requests.find(recorded.id()).orElseThrow().status());
        assertEquals(before, dutiesOf(away), "a rejected request moves no duty");
        assertTrue(workspace.changes().isEmpty());
    }

    // ── Confirming is the only thing that moves a duty ────────────────────────────────────

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void confirmingAnAbsenceReassignsTheirRoomsAndShowsTheDiff() throws Exception {
        String away = someoneOnDuty();
        int dutiesBefore = workspace.result().plan().duties().all().size();
        LeaveRequest recorded = recordWholeSession(away);

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/confirm").with(csrf()))
                .andExpect(redirectedUrl("/disruption"));

        assertEquals(LeaveStatus.COMPLETED, requests.find(recorded.id()).orElseThrow().status());
        assertTrue(dutiesOf(away).isEmpty(), "they keep no duties");
        assertEquals(dutiesBefore, workspace.result().plan().duties().all().size(),
                "every room still has an invigilator");
        assertEquals(away, workspace.changes().get(0).repair().absent().getId());

        mvc.perform(get("/disruption"))
                .andExpect(content().string(containsString("What changed")))
                .andExpect(content().string(containsString("was confirmed absent")));
    }

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void everyChangeIsListedNewestFirstButOnlyForTheOffice() throws Exception {
        String first = someoneOnDuty();
        mvc.perform(post("/disruption/leave/" + recordWholeSession(first).id() + "/confirm").with(csrf()));
        String second = someoneOnDuty();
        mvc.perform(post("/disruption/leave/" + recordWholeSession(second).id() + "/confirm").with(csrf()));

        assertEquals(2, workspace.changes().size(), "the earlier change is still listed");
        assertEquals(second, workspace.changes().get(0).repair().absent().getId(), "newest first");
        assertTrue(workspace.changes().get(1).headline().contains(first));

        // Who was away is the office's business: a professor's page does not show it.
        mvc.perform(get("/disruption").with(user("prof@thapar.edu").roles("PROFESSOR")))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("What changed"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("was confirmed absent"))));
    }

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void onlyTheDutiesInsideTheAbsenceAreReassigned() throws Exception {
        String away = someoneOnDuty();
        LocalDate firstDay = firstExamDay();
        List<String> onOtherDays = workspace.result().plan().duties().forFaculty(away).stream()
                .filter(duty -> !workspace.result().plan().slot(duty.slotId()).getDate().equals(firstDay))
                .map(Assignment::slotId).sorted().toList();

        mvc.perform(post("/disruption/leave").with(csrf())
                .param("facultyId", away)
                .param("from", firstDay + "T00:00")
                .param("to", firstDay.plusDays(1) + "T00:00"));
        LeaveRequest recorded = requests.all().get(0);

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/confirm").with(csrf()));

        assertEquals(onOtherDays, dutiesOf(away), "duties outside the absence stay with them");
    }

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void theReplacementIsConflictFreeAndTheWholePlanIsRecheckeed() throws Exception {
        LeaveRequest recorded = recordWholeSession(someoneOnDuty());

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/confirm").with(csrf()));

        assertTrue(workspace.result().checks().stream().allMatch(check -> check.satisfied()),
                "the repaired plan is re-checked and still holds: " + workspace.result().problems());
        mvc.perform(get("/workloads")).andExpect(status().isOk());
        mvc.perform(get("/exam-plan.xlsx")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void confirmingAnAbsenceThatTouchesNoDutyChangesNothing() throws Exception {
        // Two invigilators per room keep everybody busy in the sample, so the absence instead
        // falls on a day with no exams at all.
        mvc.perform(post("/disruption/leave").with(csrf())
                        .with(user("boss@thapar.edu").roles("ADMIN"))
                        .param("facultyId", someoneOnDuty())
                        .param("from", "2026-12-25T09:00")
                        .param("to", "2026-12-25T17:00")
                        .param("reason", "Holiday"))
                .andExpect(redirectedUrl("/disruption"));
        LeaveRequest recorded = requests.all().get(0);

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/confirm").with(csrf()));

        assertEquals(LeaveStatus.CONFIRMED, requests.find(recorded.id()).orElseThrow().status(),
                "confirmed, but there was nothing to reassign so it is not completed");
        assertTrue(workspace.changes().isEmpty(), "nothing was applied");
    }

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void aRequestCannotBeDecidedTwice() throws Exception {
        LeaveRequest recorded = recordWholeSession(someoneOnDuty());
        mvc.perform(post("/disruption/leave/" + recorded.id() + "/reject").with(csrf()));

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/confirm").with(csrf()))
                .andExpect(redirectedUrl("/disruption"));

        assertEquals(LeaveStatus.REJECTED, requests.find(recorded.id()).orElseThrow().status(),
                "the first decision stands");
        assertTrue(workspace.changes().isEmpty());
    }

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void decidingARequestThatDoesNotExistIsRefused() throws Exception {
        mvc.perform(post("/disruption/leave/999999/confirm").with(csrf()))
                .andExpect(redirectedUrl("/disruption"));

        assertTrue(workspace.changes().isEmpty());
    }

    // ── Who may do what ──────────────────────────────────────────────────────────────────

    @Test
    @WithMockUser(username = "prof@thapar.edu")
    void aProfessorCannotConfirmARecordedAbsence() throws Exception {
        String away = someoneOnDuty();
        List<String> before = dutiesOf(away);
        LeaveRequest recorded = recordWholeSession(away);

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/confirm").with(csrf()))
                .andExpect(status().isForbidden());

        assertEquals(LeaveStatus.PENDING, requests.find(recorded.id()).orElseThrow().status());
        assertEquals(before, dutiesOf(away), "a professor cannot move duties by confirming leave");
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu")
    void aProfessorMayNotRejectARequestEither() throws Exception {
        LeaveRequest recorded = recordWholeSession(someoneOnDuty());

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/reject").with(csrf()))
                .andExpect(status().isForbidden());

        assertEquals(LeaveStatus.PENDING, requests.find(recorded.id()).orElseThrow().status());
    }

    @Test
    void aStrangerCannotSeeOrRecordOrDecideAnything() throws Exception {
        mvc.perform(get("/disruption")).andExpect(status().is3xxRedirection());
        mvc.perform(post("/disruption/leave").with(csrf())
                        .param("facultyId", "F01").param("wholeSession", "yes"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/disruption/leave/1/confirm").with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertTrue(requests.all().isEmpty());
    }

    @Test
    @WithMockUser(username = "admin@thapar.edu", roles = "ADMIN")
    void everyLeaveFormIsCsrfProtected() throws Exception {
        String away = someoneOnDuty();
        List<String> before = dutiesOf(away);

        mvc.perform(post("/disruption/leave").with(user("boss@thapar.edu").roles("ADMIN"))
                        .param("facultyId", away).param("wholeSession", "yes"))
                .andExpect(status().isForbidden());
        LeaveRequest recorded = recordWholeSession(away);
        mvc.perform(post("/disruption/leave/" + recorded.id() + "/confirm"))
                .andExpect(status().isForbidden());

        assertEquals(LeaveStatus.PENDING, requests.find(recorded.id()).orElseThrow().status());
        assertEquals(before, dutiesOf(away));
        assertFalse(requests.all().isEmpty(), "only the request made with a token was stored");
        assertEquals(1, requests.all().size());
    }

    /**
     * Recorded absences outlive a restart, so they must be reviewable even when no plan is
     * loaded. They used to sit inside the block the page hides when nothing is planned, which
     * made a pending request invisible until somebody re-imported the session — a problem that
     * only appeared once the database stopped being wiped on every restart.
     */
    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void aPendingRequestIsStillVisibleWhenNoPlanIsLoaded() throws Exception {
        LeaveRequest recorded = recordWholeSession(someoneOnDuty());
        workspace.setData(null);

        mvc.perform(get("/disruption"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("No plan yet")))
                .andExpect(content().string(containsString("Leave requests")))
                .andExpect(content().string(containsString("Reported sick")))
                .andExpect(content().string(containsString("Pending")));

        assertEquals(LeaveStatus.PENDING, requests.find(recorded.id()).orElseThrow().status());
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void aRequestCanBeRejectedWithNoPlanLoaded() throws Exception {
        LeaveRequest recorded = recordWholeSession(someoneOnDuty());
        workspace.setData(null);

        mvc.perform(post("/disruption/leave/" + recorded.id() + "/reject").with(csrf()))
                .andExpect(redirectedUrl("/disruption"));

        assertEquals(LeaveStatus.REJECTED, requests.find(recorded.id()).orElseThrow().status());
    }
}
