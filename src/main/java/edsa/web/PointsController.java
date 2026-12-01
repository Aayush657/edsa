package edsa.web;

import edsa.core.CreditRules;
import edsa.data.DutyPointRepository;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Workload credits for every teacher, the history behind them, and the decisions only the
 * examination office takes: verifying that rewarded duties were done, and approving leave-credit
 * redemptions. Administrators only.
 *
 * <p>The teachers listed are the loaded session's invigilators; when that session is the imported
 * workbook, its unavailable members and their emails are added from the stored records. Anybody
 * with credits from an earlier session but not listed now still gets a row, so nothing ever
 * disappears from the page.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class PointsController {

    private final DutyPointRepository points;
    private final CreditWorkflow credits;

    public PointsController(DutyPointRepository points, CreditWorkflow credits) {
        this.points = points;
        this.credits = credits;
    }

    @GetMapping("/points")
    public String page(Model model) {
        List<DutyPointRepository.Entry> history = points.history();
        model.addAttribute("teachers", credits.teachers());
        model.addAttribute("history", history);
        model.addAttribute("redemptions", points.redemptions());
        CreditRules rules = credits.rules();
        model.addAttribute("voluntaryLabel", CreditRules.signed(rules.voluntaryDuty()));
        model.addAttribute("emergencyLabel", CreditRules.signed(rules.emergencyCover()));
        model.addAttribute("missedLabel", CreditRules.signed(rules.missedDuty()));
        model.addAttribute("perLeaveLabel", CreditRules.plain(rules.perLeaveCredit()));
        return "points";
    }

    /** Confirms a rewarded duty was done, so its credit counts. */
    @PostMapping("/points/entries/{id}/verify")
    public String verify(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            credits.verify(id, authentication.getName());
            flash.addFlashAttribute("notice", "Verified entry #" + id + ". Its credit now counts.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/points";
    }

    @PostMapping("/points/redemptions/{id}/approve")
    public String approveRedemption(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            DutyPointRepository.Redemption approved = credits.approveRedemption(id, authentication.getName());
            flash.addFlashAttribute("notice", "Recorded one leave credit for " + approved.facultyName()
                    + ". Any actual leave still needs approving under institutional policy.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/points";
    }

    @PostMapping("/points/redemptions/{id}/reject")
    public String rejectRedemption(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            credits.rejectRedemption(id, authentication.getName());
            flash.addFlashAttribute("notice", "Rejected redemption request #" + id + ". The credits are free again.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/points";
    }

}
