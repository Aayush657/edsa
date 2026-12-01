package edsa.web;

import edsa.auth.AccountService;
import edsa.auth.AppUser;
import edsa.auth.RegistrationService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Accounts and registration requests, for administrators only.
 *
 * <p>Professors register themselves; each registration waits here until an administrator
 * approves it — linking it to the imported faculty record it matches — or rejects it. An
 * administrator can still create an account by hand. An account is switched off rather than
 * deleted, so the duty history it is attached to still makes sense.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class UserAdminController {

    private final AccountService accounts;
    private final RegistrationService registrations;

    public UserAdminController(AccountService accounts, RegistrationService registrations) {
        this.accounts = accounts;
        this.registrations = registrations;
    }

    @GetMapping("/users")
    public String page(Model model) {
        model.addAttribute("accounts", accounts.all());
        model.addAttribute("registrations", registrations.pending());
        return "users";
    }

    @PostMapping("/users")
    public String create(@RequestParam String email,
                         @RequestParam String displayName,
                         @RequestParam String password,
                         @RequestParam(defaultValue = AppUser.PROFESSOR) String role,
                         RedirectAttributes flash) {
        try {
            accounts.register(email, password, displayName, role);
            flash.addFlashAttribute("notice", "Created an account for " + email.trim().toLowerCase());
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/users";
    }

    @PostMapping("/users/registrations/{id}/approve")
    public String approve(@PathVariable long id, @RequestParam(defaultValue = AppUser.PROFESSOR) String role,
                          RedirectAttributes flash) {
        try {
            RegistrationService.Request approved = registrations.approve(id, role);
            flash.addFlashAttribute("notice", "Approved " + approved.account().displayName()
                    + ", linked to faculty record " + approved.record().id() + ". They can sign in now.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/users";
    }

    @PostMapping("/users/registrations/{id}/reject")
    public String reject(@PathVariable long id, RedirectAttributes flash) {
        try {
            AppUser rejected = registrations.reject(id);
            flash.addFlashAttribute("notice", "Rejected the registration from " + rejected.email() + ".");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/users";
    }

    @PostMapping("/users/active")
    public String setActive(@RequestParam String email, @RequestParam boolean active, RedirectAttributes flash) {
        try {
            accounts.setActive(email, active);
            flash.addFlashAttribute("notice", (active ? "Enabled " : "Disabled ") + email);
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/users";
    }
}
