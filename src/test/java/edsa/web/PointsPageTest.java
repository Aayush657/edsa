package edsa.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edsa.core.AbsenceWindow;
import edsa.core.Assignment;
import edsa.core.DutyHandover;
import edsa.core.ExamPlan;
import edsa.core.Faculty;
import edsa.core.LeaveRequest;
import edsa.data.DutyOfferRepository;
import edsa.data.DutyPointRepository;
import edsa.data.SampleData;

import java.math.BigDecimal;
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
 * Workload credits: 1.5 for an emergency cover, 1 for a duty taken over voluntarily, counted only
 * once verified, never twice for the same duty, redeemable five for one leave credit with an
 * administrator's approval — and the whole ledger seen only by an administrator.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PointsPageTest {

    private static final String BOSS = "boss@thapar.edu";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Workspace workspace;

    @Autowired
    private LeaveWorkflow leave;

    @Autowired
    private CreditWorkflow credits;

    @Autowired
    private DutyPointRepository ledger;

    @Autowired
    private DutyOfferRepository offers;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void freshSessionAndNoCredits() {
        jdbc.update("DELETE FROM duty_point");
        jdbc.update("DELETE FROM credit_redemption");
        jdbc.update("DELETE FROM duty_offer");
        jdbc.update("DELETE FROM leave_request");
        workspace.setData(SampleData.load());
    }

    private static Viewers.Viewer faculty(String id) {
        return new Viewers.Viewer(id.toLowerCase() + "@thapar.edu", false, false, id);
    }

    private BigDecimal sum(String where, Object... arguments) {
        BigDecimal total = jdbc.queryForObject("SELECT COALESCE(SUM(points), 0) FROM duty_point WHERE " + where,
                BigDecimal.class, arguments);
        return total == null ? BigDecimal.ZERO : total;
    }

    private LeaveRequest absenceOf(String facultyId) {
        return leave.record(facultyId, AbsenceWindow.wholeSession(), "Reported sick", leave.defaultDeadline());
    }

    private void verifiedCredits(String facultyId, String amount, int rows) {
        for (int index = 0; index < rows; index++) {
            jdbc.update("INSERT INTO duty_point (faculty_id, faculty_name, points, kind, status, duty_key, reason) "
                    + "VALUES (?, 'Teacher', ?, 'EMERGENCY', 'VERIFIED', ?, 'Earlier cover')",
                    facultyId, new BigDecimal(amount), "DUTY:OLD" + index + ":R1");
        }
    }

    // ── Emergency cover ────────────────────────────────────────────────────────────────────

    @Test
    void aConfirmedAbsenceCostsTheAbsentTeacherAndRewardsEachEmergencyCoverWithOneAndAHalf() {
        int dutiesOfF01 = workspace.result().plan().duties().forFaculty("F01").size();

        leave.confirmAndReassign(absenceOf("F01").id(), BOSS);

        assertEquals(0, sum("faculty_id = 'F01'").compareTo(BigDecimal.valueOf(-dutiesOfF01)),
                "one credit off per duty the absence took");
        assertEquals(0, sum("kind = 'EMERGENCY' AND status = 'PENDING'")
                .compareTo(new BigDecimal("1.5").multiply(BigDecimal.valueOf(dutiesOfF01))),
                "1.5 to whoever covered each of them, waiting for verification");
    }

    @Test
    void anUnverifiedRewardDoesNotCountUntilAnAdministratorVerifiesIt() {
        leave.confirmAndReassign(absenceOf("F01").id(), BOSS);
        DutyPointRepository.Entry cover = ledger.history().stream()
                .filter(entry -> "EMERGENCY".equals(entry.kind())).findFirst().orElseThrow();

        assertEquals(0, credits.summaryOf(cover.facultyId()).balance().signum(), "pending is not counted");

        credits.verify(cover.id(), BOSS);

        assertEquals(0, credits.summaryOf(cover.facultyId()).balance().compareTo(new BigDecimal("1.5")));
        assertThrows(IllegalArgumentException.class, () -> credits.verify(cover.id(), BOSS), "verified only once");
    }

    @Test
    void theSameDutyIsNeverCreditedTwice() {
        leave.confirmAndReassign(absenceOf("F01").id(), BOSS);
        List<DutyPointRepository.Entry> before = ledger.history();
        DutyPointRepository.Entry cover = before.stream()
                .filter(entry -> "EMERGENCY".equals(entry.kind())).findFirst().orElseThrow();
        String slotAndRoom = jdbc.queryForObject("SELECT duty_key FROM duty_point WHERE id = ?", String.class, cover.id());

        // The same duty again, this time as a voluntary one: refused by its duty key.
        int added = ledger.record(null, List.of(new edsa.core.DutyPoint(cover.facultyId(), cover.facultyName(),
                BigDecimal.ONE, edsa.core.DutyPoint.Kind.VOLUNTARY, slotAndRoom, true, "Duplicate")));

        assertEquals(0, added);
        assertEquals(before.size(), ledger.history().size());
    }

    @Test
    void aRejectedOrPendingAbsenceEarnsNothing() {
        absenceOf("F02");
        leave.reject(absenceOf("F01").id(), BOSS);

        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM duty_point", Integer.class));
    }

    // ── Voluntary extra duty ───────────────────────────────────────────────────────────────

    /** A junior's duty and a colleague free to take it, found in the sample plan. */
    private String[] offerableDutyAndVolunteer() {
        ExamPlan plan = workspace.result().plan();
        for (Assignment duty : plan.duties().all()) {
            Faculty holder = plan.data().facultyMember(duty.facultyId());
            if (holder.isSenior()) {
                continue;
            }
            for (Faculty volunteer : plan.data().faculty()) {
                if (DutyHandover.refusal(plan, duty.slotId(), duty.roomId(), holder.getId(), volunteer.getId(),
                        List.of()) == null) {
                    return new String[] {duty.slotId(), duty.roomId(), holder.getId(), volunteer.getId()};
                }
            }
        }
        throw new AssertionError("the sample plan has no duty a colleague could take");
    }

    @Test
    void aDutyTakenOverVoluntarilyMovesOnApprovalAndEarnsOneCreditOnceVerified() {
        String[] duty = offerableDutyAndVolunteer();
        long offer = credits.offer(faculty(duty[2]), duty[0], duty[1]);
        credits.take(faculty(duty[3]), offer);

        credits.approveOffer(offer, BOSS);

        assertTrue(workspace.result().plan().duties().forSlot(duty[0]).contains(new Assignment(duty[0], duty[1], duty[3])),
                "the volunteer now holds the duty");
        assertTrue(workspace.result().isUsable(), "every rule still holds");
        DutyPointRepository.Entry extra = ledger.historyOf(duty[3]).get(0);
        assertEquals("VOLUNTARY", extra.kind());
        assertEquals(0, extra.points().compareTo(BigDecimal.ONE));
        assertTrue(extra.isPending());
        assertEquals(0, ledger.historyOf(duty[2]).size(), "handing over voluntarily costs the holder nothing");
    }

    @Test
    void nobodyCanOfferADutyThatIsNotTheirsOrTakeTheirOwn() {
        String[] duty = offerableDutyAndVolunteer();

        assertThrows(IllegalArgumentException.class, () -> credits.offer(faculty(duty[3]), duty[0], duty[1]));
        long offer = credits.offer(faculty(duty[2]), duty[0], duty[1]);
        assertThrows(IllegalArgumentException.class, () -> credits.offer(faculty(duty[2]), duty[0], duty[1]),
                "offered once only");
        assertThrows(IllegalArgumentException.class, () -> credits.take(faculty(duty[2]), offer));
    }

    @Test
    void anOfferNobodyHasTakenCannotBeApproved() {
        String[] duty = offerableDutyAndVolunteer();
        long offer = credits.offer(faculty(duty[2]), duty[0], duty[1]);

        assertThrows(IllegalArgumentException.class, () -> credits.approveOffer(offer, BOSS));
        assertEquals("OPEN", offers.find(offer).orElseThrow().status());
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu", roles = "PROFESSOR")
    void onlyAnAdministratorCanApproveAHandover() throws Exception {
        mvc.perform(post("/duties/offers/1/approve").with(csrf())).andExpect(status().isForbidden());
    }

    // ── Redemption ─────────────────────────────────────────────────────────────────────────

    @Test
    void fiveVerifiedCreditsCanBeRedeemedForOneLeaveCreditWithApproval() {
        verifiedCredits("F03", "1.5", 4);   // 6 credits

        assertEquals(1, credits.summaryOf("F03").leaveCredits());
        long request = credits.requestLeaveCredit(faculty("F03"));
        assertEquals(0, credits.summaryOf("F03").leaveCredits(), "the credits are held while it waits");
        assertThrows(IllegalArgumentException.class, () -> credits.requestLeaveCredit(faculty("F03")),
                "held credits cannot be spent twice");

        credits.approveRedemption(request, BOSS);

        assertEquals(0, credits.summaryOf("F03").balance().compareTo(BigDecimal.ONE), "6 - 5 redeemed");
        assertEquals("REDEEMED", ledger.historyOf("F03").get(0).kind());
    }

    @Test
    void tooFewCreditsCannotBeRedeemedAndARejectionFreesTheHold() {
        verifiedCredits("F03", "1", 3);
        assertThrows(IllegalArgumentException.class, () -> credits.requestLeaveCredit(faculty("F03")));

        verifiedCredits("F04", "1", 5);
        long request = credits.requestLeaveCredit(faculty("F04"));
        credits.rejectRedemption(request, BOSS);

        assertEquals(1, credits.summaryOf("F04").leaveCredits());
        assertEquals(0, credits.summaryOf("F04").balance().compareTo(new BigDecimal("5")), "nothing was spent");
    }

    // ── Who sees what ──────────────────────────────────────────────────────────────────────

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void anAdministratorSeesEveryTeacherTheirCreditsAndWhatAwaitsVerification() throws Exception {
        leave.confirmAndReassign(absenceOf("F01").id(), BOSS);

        mvc.perform(get("/points"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Dr. Meera Nair")))
                .andExpect(content().string(containsString("Prof. Arun Sethi")))
                .andExpect(content().string(containsString("−1")))
                .andExpect(content().string(containsString("+1.5")))
                .andExpect(content().string(containsString("Verify")))
                .andExpect(content().string(containsString("Leave credits")));
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void anAdministratorHasACreditsTab() throws Exception {
        mvc.perform(get("/"))
                .andExpect(content().string(containsString("href=\"/points\"")));
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu", roles = "PROFESSOR")
    void aProfessorCannotOpenTheCreditsPageOrDecideAnything() throws Exception {
        mvc.perform(get("/points")).andExpect(status().isForbidden());
        mvc.perform(post("/points/entries/1/verify").with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/points/redemptions/1/approve").with(csrf())).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "senior@thapar.edu", roles = "SENIOR")
    void seniorFacultyCannotOpenTheCreditsPageEither() throws Exception {
        mvc.perform(get("/points")).andExpect(status().isForbidden());
    }

    @Test
    void aProfessorSeesTheirOwnWorkloadAndCreditsButNobodyElses() throws Exception {
        jdbc.update("DELETE FROM app_user WHERE email = 'kavita@thapar.edu'");
        jdbc.update("INSERT INTO app_user (email, password_hash, display_name, role, active, status, faculty_id) "
                + "VALUES ('kavita@thapar.edu', 'x', 'Prof. Kavita Iyer', 'PROFESSOR', TRUE, 'APPROVED', 'F05')");
        try {
            mvc.perform(get("/workloads").with(org.springframework.security.test.web.servlet.request
                            .SecurityMockMvcRequestPostProcessors.user("kavita@thapar.edu").roles("PROFESSOR")))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("My workload")))
                    .andExpect(content().string(containsString("My credits")))
                    .andExpect(content().string(containsString("Prof. Kavita Iyer")))
                    .andExpect(content().string(not(containsString("Dr. Meera Nair"))))
                    .andExpect(content().string(not(containsString("Duties per invigilator"))));
        } finally {
            jdbc.update("DELETE FROM app_user WHERE email = 'kavita@thapar.edu'");
        }
    }

    @Test
    @WithMockUser(username = "prof@thapar.edu", roles = "PROFESSOR")
    void aProfessorIsNotShownTheCreditsTab() throws Exception {
        mvc.perform(get("/"))
                .andExpect(content().string(not(containsString("href=\"/points\""))));
    }
}
