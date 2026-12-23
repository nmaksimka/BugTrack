package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.release.ReleaseService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.UUID;

@Controller
public class ReleaseController {
    private final ReleaseService releaseService;
    private final ProjectService projectService;

    public ReleaseController(ReleaseService releaseService, ProjectService projectService) {
        this.releaseService = releaseService;
        this.projectService = projectService;
    }

    @GetMapping("/projects/{projectId}/releases")
    public String list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId, Model model) {
        model.addAttribute("form", new ReleaseForm("", "", null));
        return listPage(user, projectId, model);
    }

    @PostMapping("/projects/{projectId}/releases")
    public String create(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId,
                         @Valid @ModelAttribute("form") ReleaseForm form, BindingResult bindingResult,
                         Model model, RedirectAttributes redirectAttributes) {
        if(!bindingResult.hasErrors()) {
            try {
                UUID id = releaseService.create(user.id(), projectId, form.version(), form.description(), form.plannedDate());
                redirectAttributes.addFlashAttribute("success", "Релиз создан");
                return "redirect:/releases/" + id;
            } catch (DomainException e) {
                model.addAttribute("error", e.getMessage());
            }
        }
        return listPage(user, projectId, model);
    }

    @GetMapping("/releases/{releaseId}")
    public String view(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId, Model model) {
        ReleaseService.ReleaseView release = releaseService.view(user.id(), releaseId);
        model.addAttribute("release", release);
        model.addAttribute("project", projectService.ref(user.id(), release.projectId()));
        return "releases/view";
    }

    @PostMapping("/releases/{releaseId}/bugs")
    public String addBug(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId,
                         @RequestParam String code, @RequestParam(defaultValue = "false") boolean blocksRelease,
                         RedirectAttributes redirectAttributes) {
        return act(redirectAttributes, releaseId, "Баг добавлен в релиз",
                () -> releaseService.addBug(user.id(), releaseId, code, blocksRelease));
    }

    @PostMapping("/releases/{releaseId}/items/{itemId}/blocking")
    public String changeBlocking(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId,
                                 @PathVariable UUID itemId, @RequestParam boolean blocksRelease,
                                 RedirectAttributes redirectAttributes) {
        return act(redirectAttributes, releaseId, "Блокировка релиза обновлена",
                () -> releaseService.changeBlocking(user.id(), releaseId, itemId, blocksRelease));
    }

    @PostMapping("/releases/{releaseId}/items/{itemId}/exclude")
    public String exclude(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId,
                          @PathVariable UUID itemId, @RequestParam String reason, RedirectAttributes redirectAttributes) {
        return act(redirectAttributes, releaseId, "Баг исключён из релиза",
                () -> releaseService.exclude(user.id(), releaseId, itemId, reason));
    }

    @PostMapping("/releases/{releaseId}/items/{itemId}/move")
    public String move(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId,
                       @PathVariable UUID itemId, @RequestParam UUID target, @RequestParam String reason,
                       RedirectAttributes redirectAttributes) {
        return act(redirectAttributes, releaseId, "Баг перенесён",
                () -> releaseService.move(user.id(), releaseId, itemId, target, reason));
    }

    @PostMapping("/releases/{releaseId}/release")
    public String release(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId, RedirectAttributes redirectAttributes) {
        return act(redirectAttributes, releaseId, "Релиз выпущен", () -> releaseService.release(user.id(), releaseId));
    }

    @PostMapping("/releases/{releaseId}/cancel")
    public String cancel(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId, RedirectAttributes redirectAttributes) {
        return act(redirectAttributes, releaseId, "Релиз отменён", () -> releaseService.cancel(user.id(), releaseId));
    }

    private String act(RedirectAttributes redirectAttributes, UUID releaseId, String success, Runnable action) {
        try {
            action.run();
            redirectAttributes.addFlashAttribute("success", success);
        } catch (DomainException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/releases/" + releaseId;
    }

    private String listPage(CurrentUser user, UUID projectId, Model model) {
        model.addAttribute("releases", releaseService.list(user.id(), projectId));
        model.addAttribute("project", projectService.ref(user.id(), projectId));
        return "releases/list";
    }

    public record ReleaseForm(
            @NotBlank(message = "Укажите версию") @Size(max = 50, message = "Не длиннее 50 символов") String version,
            @Size(max = 2000, message = "Не длиннее 2000 символов") String description,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)LocalDate plannedDate
            ) {}
}
