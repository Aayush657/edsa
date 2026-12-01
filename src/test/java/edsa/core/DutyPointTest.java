package edsa.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** Credits for a confirmed absence: the configured cost per missed duty, 1.5 per emergency cover. */
class DutyPointTest {

    private final AbsenceRepairer repairer = new AbsenceRepairer();
    private final CreditRules rules = CreditRules.defaults();

    /** CS301 at 09:00 and EC301 at 14:00, one room each: F1 takes the first, F2 the second. */
    private static ExamPlan plan(int invigilators) {
        ExamData data = new ExamData(
                Stream.concat(TestData.students("S", 5, "CS301").stream(),
                        TestData.students("T", 5, "EC301").stream()).toList(),
                TestData.rooms(2, 10),
                TestData.faculty(invigilators),
                List.of(TestData.exam("E1", "CS301", LocalTime.of(9, 0)),
                        TestData.exam("E2", "EC301", LocalTime.of(14, 0))));
        return new ExamPlanner().plan(data, ExamMode.MIDSEM).plan();
    }

    private List<DutyPoint> pointsFor(ExamPlan plan, String absent, AbsenceWindow window, CreditRules rules) {
        return DutyPoint.earnedBy(plan, window, repairer.repair(plan, absent, window), rules);
    }

    private static List<String> summary(List<DutyPoint> points) {
        return points.stream().map(point -> point.facultyId() + ":" + CreditRules.signed(point.points())
                + ":" + point.kind()).toList();
    }

    @Test
    void theAbsentTeacherLosesACreditAndTheEmergencyCoverGainsOneAndAHalf() {
        List<DutyPoint> points = pointsFor(plan(3), "F1", AbsenceWindow.wholeSession(), rules);

        assertEquals(List.of("F1:−1:MISSED", "F3:+1.5:EMERGENCY"), summary(points));
        assertTrue(points.get(0).reason().contains("CS301"), points.get(0).reason());
        assertTrue(points.get(1).reason().contains("Faculty 1"), points.get(1).reason());
    }

    @Test
    void aRewardWaitsForVerificationButAMissedDutyCountsAtOnce() {
        List<DutyPoint> points = pointsFor(plan(3), "F1", AbsenceWindow.wholeSession(), rules);

        assertEquals(List.of(false, true), points.stream().map(DutyPoint::needsVerification).toList());
    }

    @Test
    void everyRewardForTheSameDutySharesOneKeySoItCannotBeCreditedTwice() {
        ExamPlan plan = plan(3);
        DutyPoint emergency = pointsFor(plan, "F1", AbsenceWindow.wholeSession(), rules).get(1);
        ExamSlot slot = plan.slot("E1");
        DutyPoint voluntary = DutyPoint.voluntary(new DutyChange(slot, emergency.dutyKey().split(":")[2],
                plan.data().facultyMember("F1"), plan.data().facultyMember("F3")), rules);

        assertEquals(emergency.dutyKey(), voluntary.dutyKey());
        assertEquals(0, voluntary.points().compareTo(BigDecimal.ONE));
    }

    @Test
    void theMissedDutyCostCanBeSwitchedOff() {
        CreditRules noPenalty = new CreditRules(BigDecimal.ONE, new BigDecimal("1.5"), BigDecimal.ZERO, new BigDecimal("5"));

        assertEquals(List.of("F3:+1.5:EMERGENCY"), summary(pointsFor(plan(3), "F1", AbsenceWindow.wholeSession(), noPenalty)));
    }

    @Test
    void anAbsenceThatMissesNoDutyEarnsNothing() {
        // F1's only duty is the morning paper; away in the afternoon misses nothing.
        AbsenceWindow afternoon = AbsenceWindow.hours(TestData.DAY, LocalTime.of(13, 0), LocalTime.of(18, 0));

        assertEquals(List.of(), pointsFor(plan(3), "F1", afternoon, rules));
    }

    @Test
    void aDutyNobodyCouldCoverStillCostsTheAbsentTeacher() {
        // F1 is the only Professor, so nobody may take either of their rooms.
        assertEquals(List.of("F1:−1:MISSED", "F1:−1:MISSED"),
                summary(pointsFor(plan(2), "F1", AbsenceWindow.wholeSession(), rules)));
    }

    @Test
    void fiveVerifiedCreditsMakeOneLeaveCredit() {
        assertEquals(0, rules.leaveCreditsFor(new BigDecimal("4.5")));
        assertEquals(1, rules.leaveCreditsFor(new BigDecimal("5")));
        assertEquals(2, rules.leaveCreditsFor(new BigDecimal("11.5")));
        assertEquals(0, rules.leaveCreditsFor(new BigDecimal("-3")));
    }
}
