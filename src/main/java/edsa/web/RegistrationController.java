package edsa.web;

import edsa.auth.RegistrationService;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Faculty self-registration. Open to anybody, because a professor without an account has no
 * other way in; what it creates cannot sign in until an administrator approves it.
 */
@Controller
public class RegistrationController {

    private final RegistrationService registrations;

    public RegistrationController(RegistrationService registrations) {
        this.registrations = registrations;
    }

    @GetMapping("/register")
    public String form() {
        return "register";
    }

    @PostMapping("/register")
    public String register(@RequestParam(required = false) String name,
                           @RequestParam(required = false) String email,
                           @RequestParam(required = false) String facultyId,
                           @RequestParam(required = false) String department,
                           @RequestParam(required = false) String password,
                           @RequestParam(required = false) String confirmPassword,
                           Model model) {
        try {
            registrations.register(name, email, facultyId, department, password, confirmPassword);
            return "redirect:/login?registered";
        } catch (IllegalArgumentException e) {
            // The form comes back filled in, except for the passwords.
            model.addAttribute("error", e.getMessage());
            model.addAttribute("name", name);
            model.addAttribute("email", email);
            model.addAttribute("facultyId", facultyId);
            model.addAttribute("department", department);
            return "register";
        }
    }
}
