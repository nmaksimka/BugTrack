package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import io.github.nmaksimka.bugtrack.user.AdminService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.UUID;

@Controller
public class AdminController {
    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/admin/users")
    public String users(Model model) {
        model.addAttribute("users", adminService.users());
        return "admin/users";
    }

    @PostMapping("/admin/users/{userId}/block")
    public String block(@AuthenticationPrincipal CurrentUser admin, @PathVariable UUID userId, RedirectAttributes redirectAttributes) {
        try {
            adminService.block(admin.id(),  userId);
            redirectAttributes.addFlashAttribute("success", "Пользователь заблокирован");
        } catch (DomainException ex) {
            redirectAttributes.addFlashAttribute("error", ex.getMessage());
        }
        return  "redirect:/admin/users";
    }

    @PostMapping("/admin/users/{userId}/unblock")
    public String unblock(@PathVariable UUID userId, RedirectAttributes redirectAttributes) {
        adminService.unblock(userId);
        redirectAttributes.addFlashAttribute("success", "Пользователь разблокирован");
        return  "redirect:/admin/users";
    }

    @PostMapping("/admin/users/{userId}/password")
    public String resetPassword(@PathVariable UUID userId, RedirectAttributes redirectAttributes) {
        String password = adminService.resetPassword(userId);
        redirectAttributes.addFlashAttribute("success", "Новый временный: " +  password + " - передайте его пользователю");
        return "redirect:/admin/users";
    }
}
