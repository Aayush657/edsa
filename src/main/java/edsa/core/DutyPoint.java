package edsa.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * One line of the workload credit ledger.
 *
 * <p>{@code dutyKey} names the duty the line is for. Every reward for a duty shares the key
 * {@code DUTY:slot:room}, and the ledger keeps one line per person per key, so the same duty can
 * never be credited twice — not even once as an emergency cover and again as a voluntary one.
 * A reward needs an administrator to verify the duty was done before it counts; a missed duty
 * counts as soon as the absence is confirmed.
 */
public record DutyPoint(String facultyId, String facultyName, BigDecimal points, Kind kind, String dutyKey,
                        boolean needsVerification, String reason) {

    public enum Kind {
        /** A duty missed through a confirmed absence. */
        MISSED,
        /** A duty covered for a colleague on confirmed leave. */
        EMERGENCY,
        /** A duty taken over voluntarily from a colleague, beyond one's own assigned duties. */
        VOLUNTARY,
        /** Credits turned into a leave credit. */
        REDEEMED
    }

    /**
     * What a confirmed absence earns and costs, worked out from the plan as it stood before the
     * repair with the same "does the absence cover this sitting" rule {@link AbsenceRepairer}
     * uses, so the ledger always matches the duties that actually moved. A duty nobody could take
     * still costs the absent invigilator.
     */
    public static List<DutyPoint> earnedBy(ExamPlan before, AbsenceWindow window, RepairResult repair,
                                           CreditRules rules) {
        List<DutyPoint> points = new ArrayList<>();
        Faculty absent = repair.absent();
        if (absent == null) {
            return points;
        }
        if (rules.missedDuty().signum() != 0) {
            for (Assignment duty : before.duties().forFaculty(absent.getId())) {
                ExamSlot slot = before.slot(duty.slotId());
                if (slot != null && window.covers(slot)) {
                    points.add(new DutyPoint(absent.getId(), absent.getName(), rules.missedDuty(), Kind.MISSED,
                            "MISSED:" + slot.getId() + ":" + duty.roomId(), false,
                            "Missed " + describe(slot, duty.roomId())));
                }
            }
        }
        for (DutyChange change : repair.changes()) {
            points.add(new DutyPoint(change.to().getId(), change.to().getName(), rules.emergencyCover(),
                    Kind.EMERGENCY, dutyKey(change.slot(), change.roomId()), true,
                    "Emergency cover: " + describe(change.slot(), change.roomId()) + " for " + absent.getName()));
        }
        return points;
    }

    /** What taking over a colleague's duty voluntarily earns. */
    public static DutyPoint voluntary(DutyChange handover, CreditRules rules) {
        return new DutyPoint(handover.to().getId(), handover.to().getName(), rules.voluntaryDuty(), Kind.VOLUNTARY,
                dutyKey(handover.slot(), handover.roomId()), true,
                "Extra duty: took " + describe(handover.slot(), handover.roomId()) + " from "
                        + handover.from().getName());
    }

    public static String dutyKey(ExamSlot slot, String roomId) {
        return "DUTY:" + slot.getId() + ":" + roomId;
    }

    public static String describe(ExamSlot slot, String roomId) {
        return slot.getPaperCode() + " in " + roomId + " on " + slot.getDate() + " "
                + slot.getStartTime() + "–" + slot.getEndTime();
    }
}
