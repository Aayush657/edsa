package edsa.web;

import edsa.core.DutyChange;
import edsa.core.ExamPlan;
import edsa.core.ExamSlot;
import edsa.core.Workload;
import edsa.data.DutyPointRepository;
import edsa.data.DutyOfferRepository;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Workloads. An administrator sees every invigilator's duties; faculty see their own — duties,
 * credits, and the duty exchange where they offer a duty or volunteer for a colleague's — and
 * nobody else's.
 */
@Controller
public class WorkloadsController {

    /** One of the signed-in teacher's own duties. */
    public record OwnDuty(ExamSlot slot, String roomId) {
    }

    private final Workspace workspace;
    private final CreditWorkflow credits;
    private final DutyPointRepository ledger;
    private final Viewers viewers;

    public WorkloadsController(Workspace workspace, CreditWorkflow credits, DutyPointRepository ledger,
                               Viewers viewers) {
        this.workspace = workspace;
        this.credits = credits;
        this.ledger = ledger;
        this.viewers = viewers;
    }

    @GetMapping("/workloads")
    public String page(Authentication authentication, Model model) {
        Viewers.Viewer viewer = viewers.of(authentication);
        model.addAttribute("hasPlan", workspace.hasPlan());
        model.addAttribute("mode", workspace.mode());
        model.addAttribute("administrator", viewer.administrator());
        List<DutyOfferRepository.Offer> offers = credits.undecidedOffers();
        if (viewer.hasFacultyRecord()) {
            model.addAttribute("ownId", viewer.facultyId());
            model.addAttribute("summary", credits.summaryOf(viewer.facultyId()));
            model.addAttribute("ownHistory", ledger.historyOf(viewer.facultyId()));
            model.addAttribute("ownRedemptions", ledger.redemptionsOf(viewer.facultyId()));
        }
        model.addAttribute("offers", offers);
        if (workspace.hasPlan()) {
            ExamPlan plan = workspace.result().plan();
            List<Workload> all = plan.workloads();
            model.addAttribute("workloads", viewer.administrator() ? all
                    : all.stream().filter(workload -> workload.member().getId().equals(viewer.facultyId())).toList());
            model.addAttribute("dutyCount", plan.duties().all().size());
            if (viewer.hasFacultyRecord()) {
                model.addAttribute("ownDuties", plan.duties().forFaculty(viewer.facultyId()).stream()
                        .map(duty -> new OwnDuty(plan.slot(duty.slotId()), duty.roomId()))
                        .filter(duty -> duty.slot() != null)
                        .toList());
            }
        }
        return "workloads";
    }

    @PostMapping("/duties/offer")
    public String offer(@RequestParam String slotId, @RequestParam String roomId, Authentication authentication,
                        RedirectAttributes flash) {
        try {
            long id = credits.offer(viewers.of(authentication), slotId, roomId);
            flash.addFlashAttribute("notice", "Offered your duty (#" + id + "). It stays yours until a colleague "
                    + "takes it and the examination office approves the handover.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/workloads";
    }

    @PostMapping("/duties/offers/{id}/take")
    public String take(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            credits.take(viewers.of(authentication), id);
            flash.addFlashAttribute("notice", "You volunteered for offer #" + id
                    + ". It becomes your duty once the examination office approves it.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/workloads";
    }

    @PostMapping("/duties/offers/{id}/withdraw")
    public String withdraw(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            credits.withdraw(viewers.of(authentication), id);
            flash.addFlashAttribute("notice", "Withdrew offer #" + id + ".");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/workloads";
    }

    @PostMapping("/duties/offers/{id}/approve")
    @PreAuthorize("hasRole('ADMIN')")
    public String approveOffer(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            DutyChange change = credits.approveOffer(id, authentication.getName());
            flash.addFlashAttribute("notice", "Approved: " + change.to().getName() + " now has "
                    + change.slot().getPaperCode() + " in " + change.roomId() + ". The extra-duty credit counts once verified.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/workloads";
    }

    @PostMapping("/duties/offers/{id}/reject")
    @PreAuthorize("hasRole('ADMIN')")
    public String rejectOffer(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            credits.rejectOffer(id, authentication.getName());
            flash.addFlashAttribute("notice", "Rejected handover #" + id + ". The duty stays with its holder.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/workloads";
    }

    @PostMapping("/credits/redeem")
    public String redeem(Authentication authentication, RedirectAttributes flash) {
        try {
            long id = credits.requestLeaveCredit(viewers.of(authentication));
            flash.addFlashAttribute("notice", "Requested one leave credit (#" + id + "). The credits are held "
                    + "until the examination office decides.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/workloads";
    }
}
