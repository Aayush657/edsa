package edsa.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalTime;
import java.util.List;

import org.junit.jupiter.api.Test;

/** A volunteer may take a colleague's duty only if the plan still keeps every rule afterwards. */
class DutyHandoverTest {

    /** One CSE paper in one room, staffed by a Professor and a junior from outside CSE. */
    private static final ExamPlan PLAN = new ExamPlanner().plan(new ExamData(
            TestData.students("S", 8, "CS301"),
            TestData.rooms(1, 20),
            List.of(TestData.member("F1", "STAFF", Post.PROFESSOR),
                    TestData.member("F2", "STAFF", Post.ASSISTANT_PROFESSOR),
                    TestData.member("F3", "STAFF", Post.PROFESSOR),
                    TestData.member("F4", "STAFF", Post.ASSOCIATE_PROFESSOR),
                    TestData.member("F5", "CSE", Post.PROFESSOR)),
            List.of(TestData.paper("E1", "CS301", LocalTime.of(9, 0), "CSE"))), ExamMode.MIDSEM).plan();

    private static final String ROOM = PLAN.duties().forSlot("E1").get(0).roomId();

    private static String refusal(String from, String to, List<Absence> away) {
        return DutyHandover.refusal(PLAN, "E1", ROOM, from, to, away);
    }

    @Test
    void theRoomIsStaffedByF1AndF2() {
        assertEquals(List.of("F1", "F2"), PLAN.duties().forSlot("E1").stream().map(Assignment::facultyId).sorted().toList());
    }

    @Test
    void aJuniorsDutyCanGoToAFreeColleague() {
        assertNull(refusal("F2", "F4", List.of()));

        RepairResult moved = DutyHandover.handOver(PLAN, "E1", ROOM, "F2", "F4", List.of());

        assertEquals(List.of("F1", "F4"),
                moved.plan().duties().forSlot("E1").stream().map(Assignment::facultyId).sorted().toList());
        assertEquals("F4", moved.changes().get(0).to().getId());
        assertTrue(new ExamPlanner().check(moved.plan()).stream().allMatch(CheckResult::satisfied));
    }

    @Test
    void theRoomsOnlyProfessorCanBeReplacedOnlyByAProfessor() {
        assertTrue(refusal("F1", "F4", List.of()).contains("needs a Professor"));
        assertNull(refusal("F1", "F3", List.of()));
    }

    @Test
    void nobodyFromThePapersDepartmentMayTakeIt() {
        assertTrue(refusal("F2", "F5", List.of()).contains("own department"));
    }

    @Test
    void someoneAlreadyInvigilatingThenCannotTakeIt() {
        assertTrue(refusal("F2", "F1", List.of()).contains("already invigilating"));
    }

    @Test
    void someoneOnConfirmedLeaveCannotTakeIt() {
        List<Absence> away = List.of(new Absence("F4", AbsenceWindow.wholeSession()));

        assertTrue(refusal("F2", "F4", away).contains("on confirmed leave"));
    }

    @Test
    void aDutyTheHolderDoesNotHaveCannotBeHandedOver() {
        assertTrue(refusal("F3", "F4", List.of()).contains("no longer"));
        assertThrows(IllegalArgumentException.class,
                () -> DutyHandover.handOver(PLAN, "E1", ROOM, "F3", "F4", List.of()));
    }
}
