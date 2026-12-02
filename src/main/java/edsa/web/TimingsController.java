package edsa.web;

import edsa.core.Exam;
import edsa.core.ExamSlot;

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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Exam timings: each paper's date and start time under the current mode. Only the examination
 * office changes them; faculty see the result on the timetable.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class TimingsController {

    /** One paper and where it stands now. */
    public record Row(Exam exam, ExamSlot slot, String department) {
    }

    private final Workspace workspace;
    private final TimingWorkflow timings;

    public TimingsController(Workspace workspace, TimingWorkflow timings) {
        this.workspace = workspace;
        this.timings = timings;
    }

    @GetMapping("/timings")
    public String page(Model model) {
        model.addAttribute("hasData", workspace.hasData());
        model.addAttribute("mode", workspace.mode());
        model.addAttribute("recent", timings.recent());
        if (workspace.hasData()) {
            Map<String, ExamSlot> slots = workspace.hasPlan()
                    ? workspace.result().plan().schedule().stream()
                    .collect(Collectors.toMap(ExamSlot::getId, Function.identity(), (first, second) -> first))
                    : Map.of();
            List<Row> rows = new ArrayList<>();
            for (Exam exam : workspace.data().exams()) {
                rows.add(new Row(exam, slots.get(exam.getId()), workspace.data().departmentOf(exam.getId())));
            }
            model.addAttribute("rows", rows);
        }
        return "timings";
    }

    @PostMapping("/timings")
    public String set(@RequestParam String examId, @RequestParam(required = false) String date,
                      @RequestParam(required = false) String start, Authentication authentication,
                      RedirectAttributes flash) {
        try {
            flash.addFlashAttribute("notice", timings.set(authentication.getName(), examId,
                    parse(date, LocalDate::parse, "date"), parse(start, LocalTime::parse, "start time")));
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
