package edsa.web;

import edsa.core.Exam;
import edsa.core.ExamData;
import edsa.core.ExamMode;
import edsa.core.ExamPlanner;
import edsa.core.ExamTiming;
import edsa.core.Faculty;
import edsa.core.PlanningResult;
import edsa.core.TimingPolicy;
import edsa.data.ExamTimingRepository;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Choosing exam dates and times, and approving what junior faculty propose.
 *
 * <p>Who may set and who may only propose is {@link TimingPolicy}. Whether a time is free is
 * answered by the real engine: the session is planned again with the timing applied, and
 * anything that newly fails — a student sitting two papers, no room free, too few invigilators
 * — is the reason the time is refused. Nothing here reimplements clash detection.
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

    /** What the signed-in person may do with this paper under the current mode, or null for nothing. */
    public TimingPolicy.Action allowed(Viewers.Viewer viewer, Exam exam) {
        try {
            return TimingPolicy.actionFor(viewer.seniorOrAdmin(), ownDepartment(viewer),
                    workspace.data().departmentOf(exam.getId()), workspace.mode());
        } catch (IllegalArgumentException refused) {
            return null;
        }
    }

    /**
     * Sets or proposes a paper's date and start time under the current mode.
     *
     * @return what happened, for the page
     * @throws IllegalArgumentException with the reason when it is not allowed or the time is not free
     */
    @Transactional
    public String submit(Viewers.Viewer viewer, String examId, LocalDate date, LocalTime start) {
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
        TimingPolicy.Action action = TimingPolicy.actionFor(viewer.seniorOrAdmin(), ownDepartment(viewer),
                workspace.data().departmentOf(examId), mode);
        ExamTiming timing = new ExamTiming(examId, exam.getSubjectCode(), mode, date, start);
        requireFree(timing);

        String when = exam.getSubjectCode() + " " + mode.label() + " on " + date + " at " + start;
        if (action == TimingPolicy.Action.PROPOSE) {
            long id = timings.propose(timing, viewer.email(), null);
            return "Proposed " + when + " (#" + id + "). It changes nothing until a senior professor approves it.";
        }
        timings.setInForce(timing, viewer.email(), null);
        workspace.compute();
        return "Scheduled " + when + ". The timetable, seating and duties have been replanned.";
    }

    /** A senior professor or an administrator approves a proposal; the time must still be free. */
    @Transactional
    public String approve(long id, Viewers.Viewer viewer) {
        ExamTimingRepository.Entry entry = proposal(id);
        if (!viewer.seniorOrAdmin()) {
            throw new IllegalArgumentException("Only senior faculty or an administrator can approve a timing");
        }
        if (workspace.hasData()) {
            requireFree(entry.timing());
        }
        if (!timings.decide(id, true, viewer.email(), null)) {
            throw new IllegalArgumentException("That proposal has already been decided");
        }
        if (workspace.hasData() && entry.timing().mode() == workspace.mode()) {
            workspace.compute();
        }
        return "Approved " + entry.timing().subjectCode() + " " + entry.timing().mode().label() + " on "
                + entry.timing().date() + " at " + entry.timing().start() + ".";
    }

    public void reject(long id, Viewers.Viewer viewer) {
        proposal(id);
        if (!viewer.seniorOrAdmin()) {
            throw new IllegalArgumentException("Only senior faculty or an administrator can reject a timing");
        }
        if (!timings.decide(id, false, viewer.email(), "Rejected; the timetable was not changed.")) {
            throw new IllegalArgumentException("That proposal has already been decided");
        }
    }

    public List<ExamTimingRepository.Entry> proposals() {
        return timings.proposals();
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

    private ExamTimingRepository.Entry proposal(long id) {
        ExamTimingRepository.Entry entry = timings.find(id)
                .orElseThrow(() -> new IllegalArgumentException("There is no timing proposal numbered " + id));
        if (!entry.isProposed()) {
            throw new IllegalArgumentException("That proposal has already been decided");
        }
        return entry;
    }

    private String ownDepartment(Viewers.Viewer viewer) {
        if (!viewer.hasFacultyRecord() || !workspace.hasData()) {
            return null;
        }
        Faculty member = workspace.data().facultyMember(viewer.facultyId());
        return member == null ? null : member.getDepartment();
    }
}
