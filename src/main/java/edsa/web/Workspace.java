package edsa.web;

import edsa.core.ExamData;
import edsa.core.ExamMode;
import edsa.core.ExamPlanner;
import edsa.core.ExamTiming;
import edsa.core.PlanningResult;
import edsa.core.RepairResult;
import edsa.core.SchedulingConfig;
import edsa.data.ExamTimingRepository;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * The data the coordinator loaded, the mode they chose, and the plan computed from the two.
 *
 * <p>One workspace for the whole application, as one examination office plans one session at a
 * time. Changing the mode or the data drops the plan built from the previous pair, so a stale
 * timetable is never left on screen: the next page load recomputes it.
 */
@Component
public class Workspace {

    /** One confirmed absence's change to the computed plan: what happened, in words, and the duties it moved. */
    public record Change(String headline, RepairResult repair) {
    }

    private final ExamPlanner planner;
    private final ExamTimingRepository timings;

    private ExamData data;
    private String source;
    private ExamMode mode = ExamMode.ENDSEM;
    private PlanningResult result;
    /** Every change since the plan was computed, newest first. */
    private final List<Change> changes = new ArrayList<>();

    public Workspace(ExamPlanner planner, ExamTimingRepository timings) {
        this.planner = planner;
        this.timings = timings;
    }

    /**
     * Plans the loaded data under the current mode, with the exam timings set or approved on the
     * Exam timings page taking the place of the workbook's own dates and times.
     */
    private PlanningResult plan() {
        return planner.plan(ExamTiming.applyAll(data, mode, timings.inForce(mode)), mode);
    }

    /** Loading data plans it straight away, so exams arrive already scheduled and staffed. */
    public synchronized void setData(ExamData data) {
        setData(data, null);
    }

    /** The same, remembering where the data came from — a workbook's file name, say — for the page. */
    public synchronized void setData(ExamData data, String source) {
        this.data = data;
        this.source = data == null ? null : source;
        this.result = data == null ? null : plan();
        changes.clear();
    }

    /** Where the loaded data came from, or null when that was not recorded. */
    public synchronized String source() {
        return source;
    }

    /** Changing the mode re-times the whole session rather than leaving a stale plan. */
    public synchronized void setMode(ExamMode mode) {
        if (this.mode != mode) {
            this.mode = mode;
            this.result = data == null ? null : plan();
            changes.clear();
        }
    }

    public synchronized ExamMode mode() {
        return mode;
    }

    public synchronized ExamData data() {
        return data;
    }

    public synchronized boolean hasData() {
        return data != null;
    }

    public synchronized boolean hasPlan() {
        return result != null;
    }

    public synchronized SchedulingConfig config() {
        return planner.config();
    }

    /** Plans the loaded data under the current mode, replacing any earlier plan and repair. */
    public synchronized PlanningResult compute() {
        result = plan();
        changes.clear();
        return result;
    }

    /**
     * Puts a repaired roster in place of the current one and re-checks it, so the pages and
     * the downloads show the plan as it now stands rather than as it was first computed.
     */
    public synchronized void applyRepair(RepairResult repair, String headline) {
        List<String> allocationProblems = new ArrayList<>(result.allocationProblems());
        allocationProblems.addAll(repair.uncovered());
        result = new PlanningResult(repair.plan(), result.schedulingProblems(),
                List.copyOf(allocationProblems), planner.check(repair.plan()));
        changes.add(0, new Change(headline, repair));
    }

    /** Every change since the plan was computed, newest first. */
    public synchronized List<Change> changes() {
        return List.copyOf(changes);
    }

    public synchronized PlanningResult result() {
        return result;
    }
}
