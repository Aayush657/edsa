package edsa.web;

import edsa.auth.AccountService;
import edsa.auth.PasswordLinks;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Choosing a password: through a one-time link from the office, or by changing one's own while
 * signed in.
 *
 * <p>{@code /set-password} is reachable without signing in, because the account cannot be signed
 * into yet. The link's secret is its only credential: random, single use, expiring, and never
 * echoed into a log.
 */
@Controller
public class PasswordController {

    private final PasswordLinks links;
    private final AccountService accounts;

    public PasswordController(PasswordLinks links, AccountService accounts) {
        this.links = links;
        this.accounts = accounts;
    }

    @GetMapping("/set-password")
    public String linkForm(@RequestParam(required = false) String token, Model model) {
        model.addAttribute("token", token);
        model.addAttribute("holder", links.holderOf(token).orElse(null));
        return "set-password";
    }

    @PostMapping("/set-password")
    public String setThroughLink(@RequestParam(required = false) String token,
                                 @RequestParam(required = false) String password,
                                 @RequestParam(required = false) String confirmation,
                                 Model model) {
        model.addAttribute("token", token);
        try {
            model.addAttribute("done", links.use(token, password, confirmation));
        } catch (IllegalArgumentException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("holder", links.holderOf(token).orElse(null));
        }
        return "set-password";
    }

    @GetMapping("/account/password")
    public String changeForm() {
        return "change-password";
    }

    @PostMapping("/account/password")
    public String change(@RequestParam(required = false) String current,
                         @RequestParam(required = false) String password,
                         @RequestParam(required = false) String confirmation,
                         Authentication authentication,
                         RedirectAttributes flash) {
        try {
            accounts.changePassword(authentication.getName(), current, password, confirmation);
            flash.addFlashAttribute("notice", "Your password has been changed.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/account/password";
    }
}
