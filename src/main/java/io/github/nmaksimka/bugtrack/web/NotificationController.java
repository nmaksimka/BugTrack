package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;

import java.util.UUID;

@Controller
public class NotificationController {

    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/notifications")
    public String list(@AuthenticationPrincipal CurrentUser user, Model model) {
        model.addAttribute("notifications", notifications.latest(user.id()));
        return "notifications/list";
    }

    @PostMapping("/notifications/{id}/open")
    public String open(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        String link = notifications.open(user.id(), id);
        return "redirect:" + (link != null && link.startsWith("/") && !link.startsWith("//") ? link : "/notifications");
    }

    @PostMapping("/notifications/read-all")
    public String readAll(@AuthenticationPrincipal CurrentUser user) {
        notifications.markAllRead(user.id());
        return "redirect:/notifications";
    }
}
