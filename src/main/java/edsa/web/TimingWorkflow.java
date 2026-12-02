package edsa.web;

import edsa.core.Exam;
import edsa.core.ExamData;
import edsa.core.ExamMode;
import edsa.core.ExamPlanner;
import edsa.core.ExamTiming;
import edsa.core.PlanningResult;
import edsa.data.ExamTimingRepository;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changing an exam's date and start time. Only the examination office does this (the controller
 * is administrators only).
 *
 * <p>Whether a time is free is answered by the real engine: the session is planned again with the
 * timing applied, and anything that newly fails — a student sitting two papers, no room free, too
 * few invigilators — is the reason the time is refused. Nothing here reimplements clash detection.
 */
@Component
public class TimingWorkflow {

    private final Workspace workspace;
    private final ExamPlanner planner;
    private final ExamTimingRepository timings;

    public TimingWorkflow(Workspace workspace, ExamPlanner planner, ExamTimingRepository timings) {
        this.workspace = workspace;
        this.planner = planner;
        this.timings = timings;
    }

    /**
     * Sets a paper's date and start time under the current mode and plans the session again.
     *
     * @return what happened, for the page
     * @throws IllegalArgumentException with the reason when the time is not free or the input is incomplete
     */
    @Transactional
    public String set(String administrator, String examId, LocalDate date, LocalTime start) {
        if (!workspace.hasData()) {
            throw new IllegalArgumentException("Load the session's data first");
        }
        Exam exam = workspace.data().exam(examId);
        if (exam == null) {
            throw new IllegalArgumentException("There is no exam " + examId + " in the loaded data");
        }
        if (date == null || start == null) {
            throw new IllegalArgumentException("Choose both a date and a start time");
        }
        ExamMode mode = workspace.mode();
        ExamTiming timing = new ExamTiming(examId, exam.getSubjectCode(), mode, date, start);
        requireFree(timing);
        timings.setInForce(timing, administrator);
        workspace.compute();
        return "Scheduled " + exam.getSubjectCode() + " " + mode.label() + " on " + date + " at " + start
                + ". The timetable, seating and duties have been replanned.";
    }

    public List<ExamTimingRepository.Entry> recent() {
        return timings.recent(20);
    }

    /**
     * Refuses a timing that makes anything newly fail. The comparison is against the session as it
     * stands, so a problem that was already there is not blamed on this change.
     */
    private void requireFree(ExamTiming timing) {
        ExamMode mode = timing.mode();
        ExamData current = ExamTiming.applyAll(workspace.data(), mode, timings.inForce(mode));
        PlanningResult before = planner.plan(current, mode);
        PlanningResult after = planner.plan(ExamTiming.applyAll(current, mode, List.of(timing)), mode);
        List<String> newlyWrong = new ArrayList<>(after.problems());
        newlyWrong.removeAll(before.problems());
        if (!newlyWrong.isEmpty()) {
            throw new IllegalArgumentException("That time is not available: " + String.join("; ",
                    newlyWrong.subList(0, Math.min(3, newlyWrong.size())))
                    + (newlyWrong.size() > 3 ? " (and " + (newlyWrong.size() - 3) + " more)" : ""));
        }
    }
}
