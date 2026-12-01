package edsa.web;

import edsa.core.Exam;
import edsa.core.ExamSlot;
import edsa.core.TimingPolicy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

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
 * Exam timings: each paper's date and start time under the current mode, set or proposed by the
 * faculty allowed to, and the proposals waiting for a senior professor. Every action is checked
 * again on the server by {@link TimingWorkflow}, whatever the page offered.
 */
@Controller
public class TimingsController {

    /** One paper's row: where it stands now and what the signed-in person may do with it. */
    public record Row(Exam exam, ExamSlot slot, String department, TimingPolicy.Action action) {

        public boolean canSet() {
            return action == TimingPolicy.Action.SET;
        }

        public boolean canPropose() {
            return action == TimingPolicy.Action.PROPOSE;
        }
    }

    private final Workspace workspace;
    private final TimingWorkflow timings;
    private final Viewers viewers;

    public TimingsController(Workspace workspace, TimingWorkflow timings, Viewers viewers) {
        this.workspace = workspace;
        this.timings = timings;
        this.viewers = viewers;
    }

    @GetMapping("/timings")
    public String page(Authentication authentication, Model model) {
        Viewers.Viewer viewer = viewers.of(authentication);
        model.addAttribute("hasData", workspace.hasData());
        model.addAttribute("mode", workspace.mode());
        model.addAttribute("canApprove", viewer.seniorOrAdmin());
        model.addAttribute("proposals", timings.proposals());
        model.addAttribute("recent", timings.recent());
        if (workspace.hasData()) {
            Map<String, ExamSlot> slots = workspace.hasPlan()
                    ? workspace.result().plan().schedule().stream()
                    .collect(Collectors.toMap(ExamSlot::getId, Function.identity(), (first, second) -> first))
                    : Map.of();
            List<Row> rows = new ArrayList<>();
            for (Exam exam : workspace.data().exams()) {
                rows.add(new Row(exam, slots.get(exam.getId()), workspace.data().departmentOf(exam.getId()),
                        timings.allowed(viewer, exam)));
            }
            model.addAttribute("rows", rows);
        }
        return "timings";
    }

    /** Sets or proposes a paper's timing; which one is decided on the server by the signed-in role. */
    @PostMapping("/timings")
    public String submit(@RequestParam String examId, @RequestParam(required = false) String date,
                         @RequestParam(required = false) String start, Authentication authentication,
                         RedirectAttributes flash) {
        try {
            flash.addFlashAttribute("notice", timings.submit(viewers.of(authentication), examId,
                    parse(date, LocalDate::parse, "date"), parse(start, LocalTime::parse, "start time")));
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/timings";
    }

    @PostMapping("/timings/{id}/approve")
    @PreAuthorize("hasAnyRole('SENIOR', 'ADMIN')")
    public String approve(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            flash.addFlashAttribute("notice", timings.approve(id, viewers.of(authentication)));
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/timings";
    }

    @PostMapping("/timings/{id}/reject")
    @PreAuthorize("hasAnyRole('SENIOR', 'ADMIN')")
    public String reject(@PathVariable long id, Authentication authentication, RedirectAttributes flash) {
        try {
            timings.reject(id, viewers.of(authentication));
            flash.addFlashAttribute("notice", "Rejected proposal #" + id + ". The timetable was not changed.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/timings";
    }

    private static <T> T parse(String value, Function<String, T> parser, String what) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return parser.apply(value.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("'" + value + "' is not a valid " + what);
        }
    }
}
