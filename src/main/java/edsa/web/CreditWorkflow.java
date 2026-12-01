package edsa.web;

import edsa.core.Absence;
import edsa.core.CreditRules;
import edsa.core.DutyChange;
import edsa.core.DutyHandover;
import edsa.core.DutyPoint;
import edsa.core.ExamPlan;
import edsa.core.ExamSlot;
import edsa.core.Faculty;
import edsa.core.RepairResult;
import edsa.data.DutyOfferRepository;
import edsa.data.DutyPointRepository;

import edsa.core.Workload;
import edsa.data.ExamDataRepository;
import edsa.data.FacultyContact;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.math.BigDecimal;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workload credits: offering a duty and volunteering for it, verifying that rewarded duties were
 * done, and turning credits into leave credits.
 *
 * <p>Holds no rule of its own: what a duty is worth is {@link CreditRules}, whether a volunteer
 * may take a duty is {@link DutyHandover}, and which ledger rows a duty earns is
 * {@link DutyPoint}. Who may do what is checked here, on the server, against the signed-in
 * {@link Viewers.Viewer} — never trusted from a form.
 */
@Component
public class CreditWorkflow {

    /** One teacher's position: verified credits, rewards awaiting verification, and what is free to redeem. */
    public record Summary(BigDecimal balance, BigDecimal pending, BigDecimal held, BigDecimal available,
                          int leaveCredits, BigDecimal perLeaveCredit) {

        public String balanceLabel() {
            return CreditRules.signed(balance);
        }

        public String pendingLabel() {
            return CreditRules.plain(pending);
        }

        public String perLeaveCreditLabel() {
            return CreditRules.plain(perLeaveCredit);
        }
    }

    /** One teacher's row. */
    public record TeacherPoints(String id, String name, String department, String post, String email,
                                boolean available, int duties, int covered, int missed, BigDecimal credits,
                                BigDecimal pending, int leaveCredits) {

        public int points() {
            return credits.signum();
        }

        /** "+2.5", "0" or "−1", with a real minus sign. */
        public String signedPoints() {
            return CreditRules.signed(credits);
        }

        public String pendingLabel() {
            return CreditRules.plain(pending);
        }
    }

    private final DutyPointRepository ledger;
    private final DutyOfferRepository offers;
    private final Workspace workspace;
    private final LeaveWorkflow leave;
    private final CreditRules rules;
    private final ExamDataRepository records;

    public CreditWorkflow(DutyPointRepository ledger, DutyOfferRepository offers, Workspace workspace,
                          LeaveWorkflow leave, CreditRules rules, ExamDataRepository records) {
        this.records = records;
        this.ledger = ledger;
        this.offers = offers;
        this.workspace = workspace;
        this.leave = leave;
        this.rules = rules;
    }

    public CreditRules rules() {
        return rules;
    }

    public Summary summaryOf(String facultyId) {
        DutyPointRepository.Tally tally = ledger.tallyOf(facultyId, null);
        return summary(tally, ledger.heldFor(facultyId));
    }

    Summary summary(DutyPointRepository.Tally tally, BigDecimal held) {
        BigDecimal available = tally.balance().subtract(held);
        return new Summary(tally.balance(), tally.pending(), held, available, rules.leaveCreditsFor(available),
                rules.perLeaveCredit());
    }

    // ---- Verification and redemption ----

    /** An administrator confirms a rewarded duty was done, so its credit counts. */
    public void verify(long entryId, String administrator) {
        if (!ledger.verify(entryId, administrator)) {
            throw new IllegalArgumentException("That entry is not waiting for verification");
        }
    }

    /**
     * Asks to turn {@code perLeaveCredit} verified credits into one leave credit. Only for one's
     * own credits; the credits are held until an administrator decides, so they cannot be spent
     * twice.
     */
    @Transactional
    public long requestLeaveCredit(Viewers.Viewer viewer) {
        if (!viewer.hasFacultyRecord()) {
            throw new IllegalArgumentException("Your account is not linked to a faculty record");
        }
        String id = viewer.facultyId();
        Summary summary = summaryOf(id);
        if (summary.available().compareTo(rules.perLeaveCredit()) < 0) {
            throw new IllegalArgumentException("A leave credit needs " + CreditRules.plain(rules.perLeaveCredit())
                    + " verified credits; you have " + CreditRules.plain(summary.available().max(BigDecimal.ZERO))
                    + " free to redeem");
        }
        Faculty member = workspace.hasData() ? workspace.data().facultyMember(id) : null;
        String name = member != null ? member.getName() : ledger.tallyOf(id, id).facultyName();
        return ledger.requestRedemption(id, name, rules.perLeaveCredit());
    }

    /**
     * Approves a redemption: the credits leave the balance as a ledger row. It records a leave
     * credit and grants no leave — actual leave stays with the administrator and institutional policy.
     */
    @Transactional
    public DutyPointRepository.Redemption approveRedemption(long id, String administrator) {
        DutyPointRepository.Redemption redemption = ledger.redemption(id)
                .orElseThrow(() -> new IllegalArgumentException("There is no redemption request numbered " + id));
        if (!redemption.isPending()) {
            throw new IllegalArgumentException("That redemption request has already been decided");
        }
        BigDecimal balance = ledger.tallyOf(redemption.facultyId(), redemption.facultyName()).balance();
        BigDecimal otherHolds = ledger.heldFor(redemption.facultyId()).subtract(redemption.credits());
        if (balance.subtract(otherHolds).compareTo(redemption.credits()) < 0) {
            throw new IllegalArgumentException(redemption.facultyName() + " no longer has "
                    + redemption.creditsLabel() + " verified credits to redeem");
        }
        if (!ledger.decideRedemption(id, true, administrator)) {
            throw new IllegalArgumentException("That redemption request has already been decided");
        }
        ledger.record(null, List.of(new DutyPoint(redemption.facultyId(), redemption.facultyName(),
                redemption.credits().negate(), DutyPoint.Kind.REDEEMED, "REDEEMED:" + id, false,
                "Redeemed for 1 leave credit (request #" + id + ")")));
        return redemption;
    }

    public void rejectRedemption(long id, String administrator) {
        if (!ledger.decideRedemption(id, false, administrator)) {
            throw new IllegalArgumentException("That redemption request is not waiting for a decision");
        }
    }

    // ---- Offering and volunteering for duties ----

    /** The holder offers one of their own duties to colleagues. */
    public long offer(Viewers.Viewer viewer, String slotId, String roomId) {
        Faculty member = ownRecord(viewer);
        ExamPlan plan = plan();
        ExamSlot slot = plan.slot(slotId);
        boolean holds = slot != null && plan.duties().forFaculty(member.getId()).stream()
                .anyMatch(duty -> duty.slotId().equals(slotId) && duty.roomId().equals(roomId));
        if (!holds) {
            throw new IllegalArgumentException("That is not one of your duties");
        }
        if (offers.isOffered(slotId, roomId, member.getId())) {
            throw new IllegalArgumentException("That duty is already offered");
        }
        return offers.offer(slotId, roomId, DutyPoint.describe(slot, roomId), member.getId(), member.getName());
    }

    /** A colleague volunteers for an open offer. The rules are checked now and again at approval. */
    public void take(Viewers.Viewer viewer, long offerId) {
        Faculty member = ownRecord(viewer);
        DutyOfferRepository.Offer offer = offers.find(offerId)
                .orElseThrow(() -> new IllegalArgumentException("There is no offer numbered " + offerId));
        if (!offer.isOpen()) {
            throw new IllegalArgumentException("That duty has already been taken");
        }
        String refusal = DutyHandover.refusal(plan(), offer.slotId(), offer.roomId(), offer.fromFacultyId(),
                member.getId(), away());
        if (refusal != null) {
            throw new IllegalArgumentException(refusal);
        }
        if (!offers.take(offerId, member.getId(), member.getName())) {
            throw new IllegalArgumentException("That duty has already been taken");
        }
    }

    /** The holder or an administrator withdraws an offer nobody has taken. */
    public void withdraw(Viewers.Viewer viewer, long offerId) {
        DutyOfferRepository.Offer offer = offers.find(offerId)
                .orElseThrow(() -> new IllegalArgumentException("There is no offer numbered " + offerId));
        if (!viewer.administrator() && !offer.fromFacultyId().equals(viewer.facultyId())) {
            throw new IllegalArgumentException("Only the holder or an administrator can withdraw that offer");
        }
        if (!offers.withdraw(offerId, viewer.email())) {
            throw new IllegalArgumentException("Only an offer nobody has taken can be withdrawn");
        }
    }

    /**
     * An administrator approves a handover: the duty moves and the volunteer's extra duty is put
     * on the ledger, waiting for verification. All in one transaction, the roster adopted last.
     */
    @Transactional
    public DutyChange approveOffer(long offerId, String administrator) {
        DutyOfferRepository.Offer offer = offers.find(offerId)
                .orElseThrow(() -> new IllegalArgumentException("There is no offer numbered " + offerId));
        if (!offer.isTaken()) {
            throw new IllegalArgumentException("Only an offer a colleague has taken can be approved");
        }
        RepairResult handover = DutyHandover.handOver(plan(), offer.slotId(), offer.roomId(), offer.fromFacultyId(),
                offer.toFacultyId(), away());
        if (!offers.decide(offerId, true, administrator)) {
            throw new IllegalArgumentException("That offer has already been decided");
        }
        DutyChange change = handover.changes().get(0);
        ledger.record(null, List.of(DutyPoint.voluntary(change, rules)));
        workspace.applyRepair(handover);
        return change;
    }

    public void rejectOffer(long offerId, String administrator) {
        if (!offers.decide(offerId, false, administrator)) {
            throw new IllegalArgumentException("Only an offer a colleague has taken can be rejected");
        }
    }

    public List<DutyOfferRepository.Offer> undecidedOffers() {
        return offers.undecided();
    }

    private ExamPlan plan() {
        if (!workspace.hasPlan()) {
            throw new IllegalArgumentException("There is no plan yet");
        }
        return workspace.result().plan();
    }

    private List<Absence> away() {
        return leave.confirmedAbsences();
    }

    /** The faculty record of the signed-in account, in the loaded session. */
    private Faculty ownRecord(Viewers.Viewer viewer) {
        if (!viewer.hasFacultyRecord()) {
            throw new IllegalArgumentException("Your account is not linked to a faculty record");
        }
        Faculty member = workspace.hasData() ? workspace.data().facultyMember(viewer.facultyId()) : null;
        if (member == null) {
            throw new IllegalArgumentException("You are not one of the invigilators in the loaded session");
        }
        return member;
    }

    /**
     * Every teacher's credits: the loaded session's invigilators, plus — when the session is the
     * imported workbook — its unavailable members and their emails, plus anybody with credits from
     * an earlier session, so nothing disappears. Highest credits first.
     */
    public List<TeacherPoints> teachers() {
        Map<String, DutyPointRepository.Tally> tallies = ledger.tallies();
        Map<String, FacultyContact> onRecord = records.facultyContacts().stream()
                .collect(Collectors.toMap(FacultyContact::id, Function.identity(), (first, second) -> first));
        List<Faculty> inSession = workspace.hasData() ? workspace.data().faculty() : List.of();
        Map<String, Integer> duties = new HashMap<>();
        if (workspace.hasPlan()) {
            for (Workload workload : workspace.result().plan().workloads()) {
                duties.put(workload.member().getId(), workload.duties());
            }
        }
        // The stored records describe this session only when every invigilator in it matches one.
        boolean sessionIsOnRecord = inSession.stream().allMatch(member ->
                onRecord.containsKey(member.getId()) && onRecord.get(member.getId()).name().equals(member.getName()));

        List<TeacherPoints> rows = new ArrayList<>();
        Set<String> listed = new HashSet<>();
        for (Faculty member : inSession) {
            FacultyContact contact = sessionIsOnRecord ? onRecord.get(member.getId()) : null;
            rows.add(row(member.getId(), member.getName(), member.getDepartment(), member.getPostLabel(),
                    contact == null ? null : contact.email(), true, duties, tallies));
            listed.add(member.getId());
        }
        if (sessionIsOnRecord) {
            for (FacultyContact contact : onRecord.values()) {
                if (listed.add(contact.id())) {
                    rows.add(row(contact.id(), contact.name(), contact.department(), null, contact.email(), false,
                            duties, tallies));
                }
            }
        }
        tallies.forEach((id, tally) -> {
            if (listed.add(id)) {
                rows.add(row(id, tally.facultyName(), null, null, null, false, duties, tallies));
            }
        });
        rows.sort(Comparator.comparing(TeacherPoints::credits).reversed().thenComparing(TeacherPoints::id));
        return rows;
    }

    private TeacherPoints row(String id, String name, String department, String post, String email,
                              boolean available, Map<String, Integer> duties,
                              Map<String, DutyPointRepository.Tally> tallies) {
        DutyPointRepository.Tally tally = tallies.getOrDefault(id, DutyPointRepository.Tally.empty(name));
        CreditWorkflow.Summary summary = summary(tally, ledger.heldFor(id));
        return new TeacherPoints(id, name, department, post, email, available, duties.getOrDefault(id, 0),
                tally.covered(), tally.missed(), tally.balance(), tally.pending(), summary.leaveCredits());
    }
}
