package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.bug.BugCard;
import io.github.nmaksimka.bugtrack.bug.BugService;
import io.github.nmaksimka.bugtrack.bug.Priority;
import io.github.nmaksimka.bugtrack.bug.Severity;
import io.github.nmaksimka.bugtrack.bug.TriageDecision;
import io.github.nmaksimka.bugtrack.bug.TriageService;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.UUID;

@Controller
public class TriageController {

    private final BugService bugService;
    private final TriageService triageService;
    private final ProjectService projectService;

    public TriageController(BugService bugService, TriageService triageService, ProjectService projectService) {
        this.bugService = bugService;
        this.triageService = triageService;
        this.projectService = projectService;
    }

    @GetMapping("/bugs/{bugId}/triage")
    public String form(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId, Model model) {
        BugCard card = bugService.card(user.id(), bugId);
        model.addAttribute("form", new TriageForm(card.version(), TriageDecision.ACCEPTED, card.priority(),
                card.severity(), null, null, null, "", ""));
        return page(user, card, model);
    }

    @PostMapping("/bugs/{bugId}/triage")
    public String decide(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                         @Valid @ModelAttribute("form") TriageForm form, BindingResult binding,
                         Model model, RedirectAttributes redirect) {
        if (!binding.hasErrors()) {
            try {
                triageService.decide(user.id(), bugId, form.toCommand());
                redirect.addFlashAttribute("success", "Решение триажа сохранено");
                return "redirect:/bugs/" + bugId;
            } catch (DomainException e) {
                model.addAttribute("error", e.getMessage());
            }
        }
        return page(user, bugService.card(user.id(), bugId), model);
    }

    private String page(CurrentUser user, BugCard card, Model model) {
        if (!card.can().triage()) {
            throw new ForbiddenException("Триаж доступен тимлиду или руководителю и только для новых багов");
        }
        model.addAttribute("card", card);
        model.addAttribute("project", projectService.ref(user.id(), card.projectId()));
        model.addAttribute("developers", triageService.developers(user.id(), card.id()));
        model.addAttribute("releases", triageService.plannedReleases(user.id(), card.id()));
        model.addAttribute("decisions", TriageDecision.values());
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("severities", Severity.values());
        return "bugs/triage";
    }

    public record TriageForm(
            long version,
            @NotNull(message = "Выберите решение") TriageDecision decision,
            Priority priority,
            Severity severity,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate deadline,
            UUID assigneeId,
            UUID releaseId,
            @Size(max = 20, message = "Номер бага слишком длинный") String duplicateOf,
            @Size(max = 2000, message = "Не длиннее 2000 символов") String reason
    ) {

        TriageService.TriageCommand toCommand() {
            return new TriageService.TriageCommand(version, decision, priority, severity, deadline, assigneeId,
                    releaseId, duplicateOf, reason);
        }
    }
}
