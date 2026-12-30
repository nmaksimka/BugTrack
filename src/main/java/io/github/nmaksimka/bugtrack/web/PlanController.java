package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.bug.PlanService;
import io.github.nmaksimka.bugtrack.bug.Priority;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.UUID;

@Controller
public class PlanController {
    private final PlanService planService;

    public PlanController(PlanService planService) {
        this.planService = planService;
    }

    @PostMapping("/bugs/{bugId}/plan")
    public String change(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                         @RequestParam long version, @RequestParam Priority priority,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)LocalDate deadline,
                         @RequestParam(required = false) String assigneeId, RedirectAttributes redirectAttributes) {
        try {
            boolean clear = "clear".equals(assigneeId);
            UUID developer = null;
            if (!clear && assigneeId != null && !assigneeId.isBlank()) {
                try {
                    developer = UUID.fromString(assigneeId);
                } catch (IllegalArgumentException ex) {
                    throw new DomainException("Некорректный исполнитель");
                }
            }
            planService.change(user.id(), bugId, new PlanService.PlanCommand(version, priority, deadline, developer, clear));
            redirectAttributes.addFlashAttribute("success", "Plan has been changed");
        } catch (DomainException error) {
            redirectAttributes.addFlashAttribute("error", error.getMessage());
        }
        return "redirect:/bugs/" + bugId;
    }
}
