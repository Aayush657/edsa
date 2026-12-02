package edsa.web;

import edsa.core.ExamPlan;
import edsa.core.ExamSlot;
import edsa.core.Workload;
import edsa.data.DutyPointRepository;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Workloads. An administrator sees every invigilator's duties; faculty see their own duties and
 * credits and nobody else's. A duty only changes hands when its holder's absence is confirmed.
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
        if (viewer.hasFacultyRecord()) {
            model.addAttribute("ownId", viewer.facultyId());
            model.addAttribute("summary", credits.summaryOf(viewer.facultyId()));
            model.addAttribute("ownHistory", ledger.historyOf(viewer.facultyId()));
            model.addAttribute("ownRedemptions", ledger.redemptionsOf(viewer.facultyId()));
        }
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
