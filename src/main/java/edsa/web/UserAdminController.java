package edsa.web;

import edsa.auth.AccountService;
import edsa.auth.AppUser;
import edsa.auth.PasswordLinks;
import edsa.auth.RegistrationService;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Accounts and registration requests, for administrators only.
 *
 * <p>Professors register themselves; each registration waits here until an administrator
 * approves it — linking it to the imported faculty record it matches — or rejects it. An
 * administrator can still create an account by hand. An account is switched off rather than
 * deleted, so the duty history it is attached to still makes sense.
 *
 * <p>Approving, creating and resetting all hand the office a one-time password link to send to
 * the account's address; the page shows it once.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class UserAdminController {

    private final AccountService accounts;
    private final RegistrationService registrations;
    private final PasswordLinks links;

    public UserAdminController(AccountService accounts, RegistrationService registrations, PasswordLinks links) {
        this.accounts = accounts;
        this.registrations = registrations;
        this.links = links;
    }

    @GetMapping("/users")
    public String page(Model model) {
        model.addAttribute("accounts", accounts.all());
        model.addAttribute("registrations", registrations.pending());
        model.addAttribute("linkExpiries", links.outstanding());
        model.addAttribute("now", LocalDateTime.now());
        return "users";
    }

    @PostMapping("/users")
    public String create(@RequestParam String email,
                         @RequestParam String displayName,
                         @RequestParam(defaultValue = AppUser.PROFESSOR) String role,
                         RedirectAttributes flash) {
        try {
            AppUser created = accounts.createAwaitingPassword(email, displayName, role);
            showLink(flash, links.issue(created.id()));
            flash.addFlashAttribute("notice", "Created an account for " + created.email()
                    + ". It works once they set a password through the link below.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/users";
    }

    @PostMapping("/users/registrations/{id}/approve")
    public String approve(@PathVariable long id, @RequestParam(defaultValue = AppUser.PROFESSOR) String role,
                          RedirectAttributes flash) {
        try {
            PasswordLinks.Issued approved = registrations.approve(id, role);
            showLink(flash, approved);
            flash.addFlashAttribute("notice", "Approved " + approved.account().displayName()
                    + ", linked to faculty record " + approved.account().facultyId()
                    + ". They can sign in once they set a password through the link below.");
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

    /** A new password link, for a forgotten password or one that may be known to somebody else. */
    @PostMapping("/users/{id}/password-link")
    public String newLink(@PathVariable long id, RedirectAttributes flash) {
        try {
            PasswordLinks.Issued issued = links.issue(id);
            showLink(flash, issued);
            flash.addFlashAttribute("notice", "The old password for " + issued.account().email()
                    + " no longer works. Send them the link below.");
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/users";
    }

    /** Shown once: the token is never stored, so a lost link means issuing a new one. */
    private static void showLink(RedirectAttributes flash, PasswordLinks.Issued issued) {
        String link = ServletUriComponentsBuilder.fromCurrentContextPath().path("/set-password")
                .queryParam("token", issued.token()).toUriString();
        String body = "Dear " + issued.account().displayName() + ",\n\nSet the password for your EDSA account ("
                + issued.account().email() + ") here. The link works once and expires on "
                + issued.expiresAt().toLocalDate() + " at " + issued.expiresAt().toLocalTime() + ".\n\n"
                + link + "\n\nExamination office";
        flash.addFlashAttribute("link", link);
        flash.addFlashAttribute("linkAccount", issued.account());
        flash.addFlashAttribute("linkExpires", issued.expiresAt().toLocalDate() + " " + issued.expiresAt().toLocalTime());
        // Encoded, so an address holding "?" or "&" cannot add recipients.
        flash.addFlashAttribute("mailto", "mailto:" + UriUtils.encode(issued.account().email(), StandardCharsets.UTF_8)
                + "?subject=" + UriUtils.encode("Your EDSA account", StandardCharsets.UTF_8)
                + "&body=" + UriUtils.encode(body, StandardCharsets.UTF_8));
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
