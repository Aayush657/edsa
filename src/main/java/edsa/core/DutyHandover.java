package edsa.core;

import java.util.Collection;

/**
 * One invigilator handing one duty to a colleague who volunteered for it.
 *
 * <p>The volunteer must keep every rule a plan is checked against: free at that time, not on
 * confirmed leave, not from the paper's department, and a Professor whenever the holder was the
 * room's only Professor. Like {@link AbsenceRepairer}, a handover builds a new roster rather than
 * editing the one in use, so it happens completely or not at all.
 */
public final class DutyHandover {

    private DutyHandover() {
    }

    /** Why {@code toId} may not take this duty from {@code fromId}, or null when they may. */
    public static String refusal(ExamPlan plan, String slotId, String roomId, String fromId, String toId,
                                 Collection<Absence> away) {
        ExamSlot slot = plan.slot(slotId);
        Assignment duty = new Assignment(slotId, roomId, fromId);
        if (slot == null || !plan.duties().forSlot(slotId).contains(duty)) {
            return "That duty is no longer " + fromId + "'s";
        }
        Faculty volunteer = plan.data().facultyMember(toId);
        if (volunteer == null) {
            return "There is no invigilator with id " + toId + " in this session";
        }
        if (toId.equals(fromId)) {
            return "That duty is already yours";
        }
        String department = plan.data().departmentOf(slotId);
        if (volunteer.belongsTo(department)) {
            return volunteer.getName() + " is from " + department + ", the paper's own department";
        }
        if (AbsenceRepairer.leavesNoProfessor(plan, duty, fromId) && !volunteer.isSenior()) {
            return "That room needs a Professor, and " + volunteer.getName() + " is not one";
        }
        for (Assignment other : plan.duties().forFaculty(toId)) {
            ExamSlot busy = plan.slot(other.slotId());
            if (busy != null && busy.overlaps(slot)) {
                return volunteer.getName() + " is already invigilating " + busy.getPaperCode() + " then";
            }
        }
        if (away.stream().anyMatch(absence -> absence.rulesOut(toId, slot))) {
            return volunteer.getName() + " is on confirmed leave then";
        }
        return null;
    }

    /**
     * The plan with the duty moved, as a repair the workspace can adopt.
     *
     * @throws IllegalArgumentException with the reason when the handover breaks a rule
     */
    public static RepairResult handOver(ExamPlan plan, String slotId, String roomId, String fromId, String toId,
                                        Collection<Absence> away) {
        String refusal = refusal(plan, slotId, roomId, fromId, toId, away);
        if (refusal != null) {
            throw new IllegalArgumentException(refusal);
        }
        DutyRoster roster = new DutyRoster();
        for (Assignment duty : plan.duties().all()) {
            boolean moving = duty.slotId().equals(slotId) && duty.roomId().equals(roomId)
                    && duty.facultyId().equals(fromId);
            roster.assign(moving ? new Assignment(slotId, roomId, toId) : duty);
        }
        Faculty from = plan.data().facultyMember(fromId);
        Faculty to = plan.data().facultyMember(toId);
        ExamPlan moved = new ExamPlan(plan.data(), plan.mode(), plan.schedule(), plan.seating(), roster);
        return new RepairResult(moved, from,
                java.util.List.of(new DutyChange(plan.slot(slotId), roomId, from, to)), java.util.List.of());
    }
}
