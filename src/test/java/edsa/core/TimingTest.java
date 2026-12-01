package edsa.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** Who may set or propose a timing, and how a timing changes what the engine plans. */
class TimingTest {

    @Test
    void seniorFacultyAndAdministratorsSetAnyPaperUnderAnyMode() {
        for (ExamMode mode : ExamMode.values()) {
            assertEquals(TimingPolicy.Action.SET, TimingPolicy.actionFor(true, null, "CSE", mode));
        }
    }

    @Test
    void juniorFacultySetQuizzesAndProposeMidsemAndEndsemForTheirOwnDepartment() {
        assertEquals(TimingPolicy.Action.SET, TimingPolicy.actionFor(false, "CSE", "CSE", ExamMode.QUIZ));
        assertEquals(TimingPolicy.Action.PROPOSE, TimingPolicy.actionFor(false, "CSE", "cse", ExamMode.MIDSEM));
        assertEquals(TimingPolicy.Action.PROPOSE, TimingPolicy.actionFor(false, "CSE", "CSE", ExamMode.ENDSEM));
    }

    @Test
    void juniorFacultyCannotTouchAnotherDepartmentsPaperOrAnyPaperWithoutARecord() {
        IllegalArgumentException other = assertThrows(IllegalArgumentException.class,
                () -> TimingPolicy.actionFor(false, "ECE", "CSE", ExamMode.QUIZ));
        assertTrue(other.getMessage().contains("own department"), other.getMessage());
        assertThrows(IllegalArgumentException.class, () -> TimingPolicy.actionFor(false, null, "CSE", ExamMode.QUIZ));
    }

    private static ExamData twoPapersSharingStudents() {
        return new ExamData(
                TestData.students("S", 6, "CS301", "CS302"),
                TestData.rooms(2, 20),
                TestData.faculty(6),
                List.of(TestData.exam("E1", "CS301", LocalTime.of(9, 0)),
                        TestData.exam("E2", "CS302", LocalTime.of(14, 0))));
    }

    @Test
    void aTimingMovesThePaperOnlyUnderItsOwnMode() {
        ExamData data = twoPapersSharingStudents();
        ExamTiming quiz = new ExamTiming("E1", "CS301", ExamMode.QUIZ, LocalDate.of(2026, 11, 11), LocalTime.of(10, 0));

        ExamData underQuiz = ExamTiming.applyAll(data, ExamMode.QUIZ, List.of(quiz));
        ExamSlot slot = new ExamPlanner().plan(underQuiz, ExamMode.QUIZ).plan().slot("E1");

        assertEquals(LocalDate.of(2026, 11, 11), slot.getDate());
        assertEquals(LocalTime.of(10, 0), slot.getStartTime());
        assertSame(data, ExamTiming.applyAll(data, ExamMode.ENDSEM, List.of(quiz)), "the Endsem timetable is untouched");
    }

    @Test
    void aTimingForAnExamIdNowUsedByAnotherPaperIsIgnored() {
        ExamData data = twoPapersSharingStudents();
        ExamTiming stale = new ExamTiming("E1", "MA101", ExamMode.MIDSEM, LocalDate.of(2026, 11, 12), LocalTime.of(9, 0));

        Exam exam = ExamTiming.applyAll(data, ExamMode.MIDSEM, List.of(stale)).exam("E1");

        assertEquals(TestData.DAY, exam.getDate());
    }

    @Test
    void theEngineReportsAStudentClashWhenTwoPapersAreSetForTheSameTime() {
        ExamData data = twoPapersSharingStudents();
        ExamTiming clash = new ExamTiming("E2", "CS302", ExamMode.MIDSEM, TestData.DAY, LocalTime.of(9, 0));

        PlanningResult result = new ExamPlanner().plan(ExamTiming.applyAll(data, ExamMode.MIDSEM, List.of(clash)),
                ExamMode.MIDSEM);

        assertFalse(result.isUsable());
        assertTrue(result.problems().stream().anyMatch(problem -> problem.contains("already sitting another paper")),
                String.valueOf(result.problems()));
        assertTrue(Stream.of("E1", "E2").anyMatch(id -> result.problems().toString().contains(id)));
    }
}
