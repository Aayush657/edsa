package edsa.core;

/**
 * Who may set a paper's date and time, and who may only propose one.
 *
 * <ul>
 *   <li>Senior faculty (Professors and subject coordinators) and administrators set any paper's
 *       timing under any mode, and approve what junior faculty propose.</li>
 *   <li>Junior faculty work only on their own department's papers: they set Quiz timings — quizzes
 *       and internal assessments — directly, and propose Midsem and Endsem timings, which change
 *       nothing until a senior approves them.</li>
 * </ul>
 */
public final class TimingPolicy {

    public enum Action {
        /** The timing takes effect at once. */
        SET,
        /** The timing waits for a senior professor or an administrator. */
        PROPOSE
    }

    private TimingPolicy() {
    }

    /**
     * @param seniorOrAdmin   whether the person is senior faculty or an administrator
     * @param ownDepartment   the department of their faculty record, or null when they have none
     * @param paperDepartment the department the paper belongs to, or null when the data does not say
     * @throws IllegalArgumentException with the reason when they may do neither
     */
    public static Action actionFor(boolean seniorOrAdmin, String ownDepartment, String paperDepartment,
                                   ExamMode mode) {
        if (seniorOrAdmin) {
            return Action.SET;
        }
        if (ownDepartment == null) {
            throw new IllegalArgumentException("Your account is not linked to a faculty record, so it has no "
                    + "papers of its own to schedule");
        }
        if (paperDepartment == null || !paperDepartment.equalsIgnoreCase(ownDepartment)) {
            throw new IllegalArgumentException("You can schedule only your own department's papers ("
                    + ownDepartment + ")" + (paperDepartment == null ? "" : "; this one belongs to " + paperDepartment));
        }
        return mode == ExamMode.QUIZ ? Action.SET : Action.PROPOSE;
    }
}
