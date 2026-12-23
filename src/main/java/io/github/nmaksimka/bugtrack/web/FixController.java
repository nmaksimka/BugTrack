package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.bug.BugCard;
import io.github.nmaksimka.bugtrack.bug.BugService;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.fix.FixDetails;
import io.github.nmaksimka.bugtrack.fix.FixService;
import io.github.nmaksimka.bugtrack.fix.Verdict;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Controller
public class FixController {
    private final BugService bugService;
    private final FixService fixService;
    private final ProjectService projectService;

    public FixController(BugService bugService, FixService fixService, ProjectService projectService) {
        this.bugService = bugService;
        this.fixService = fixService;
        this.projectService = projectService;
    }

    @GetMapping("/bugs/{bugId}/fix")
    public String submitForm(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId, Model model) {
        BugCard bugCard = bugService.card(user.id(), bugId);
        model.addAttribute("form", new SubmitForm(bugCard.version(), null, "", "", "", "", bugCard.environment(), ""));
        return submitPage(user, bugCard, model);
    }

    @PostMapping("/bugs/{bugId}/fix")
    public String submit(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                         @Valid @ModelAttribute("form") SubmitForm form, BindingResult bindingResult, Model model, RedirectAttributes redirectAttributes) {
        if(!bindingResult.hasErrors()) {
            try {
                fixService.submit(user.id(), bugId, form.toCommand());
                redirectAttributes.addFlashAttribute("success", "Исправление передано на проверку");
                return "redirect:/bugs/" + bugId;
            } catch (DomainException e) {
                model.addAttribute("error", e.getMessage());
            }
        }
        return submitPage(user, bugService.card(user.id(), bugId), model);
    }

    @PostMapping("/bugs/{bugId}/claim-review")
    public String claimReview(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                              @RequestParam long version, RedirectAttributes redirect) {
        try {
            fixService.claimReview(user.id(), bugId, version);
            redirect.addFlashAttribute("success", "Проверка взята в работу");
        } catch (DomainException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/bugs/" + bugId;
    }

    @GetMapping("/bugs/{bugId}/verify")
    public String verifyForm(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId, Model model) {
        BugCard bugCard = bugService.card(user.id(), bugId);
        model.addAttribute("form", new VerifyForm(bugCard.version(), Verdict.CONFIRMED, "", null, ""));
        return verifyPage(user, bugCard, model);
    }

    @PostMapping("/bugs/{bugId}/verify")
    public String verify(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId, @Valid @ModelAttribute("form") VerifyForm form, BindingResult bindingResult,
                         @RequestParam(name = "files", required = false) List<MultipartFile> files,
                         Model model, RedirectAttributes redirectAttributes) {
        if(!bindingResult.hasErrors()) {
            try {
                fixService.verify(user.id(), bugId, form.toCommand(), files);
                redirectAttributes.addFlashAttribute("success", form.verdict().getTitle());
                return "redirect:/bugs/" + bugId;
            } catch (DomainException e) {
                model.addAttribute("error", e.getMessage());
            }
        }
        return verifyPage(user, bugService.card(user.id(), bugId), model);
    }

    @PostMapping("/bugs/{bugId}/obstacle")
    public String obstacle(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                           @RequestParam(defaultValue = "") String text, RedirectAttributes redirectAttributes) {
        if(text.isEmpty() || text.length() > 2000) {
            redirectAttributes.addFlashAttribute("error", "Опишите препятствие, не длиннее 2000 символов");
            return "redirect:/bugs/" + bugId + "/verify";
        }
        try {
            fixService.recordObstacle(user.id(), bugId, text);
            redirectAttributes.addFlashAttribute("success", "Препятствие записано, баг остаётся на проверке");
        } catch (DomainException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/bugs/" + bugId;
    }

    private String submitPage(CurrentUser user, BugCard bugCard, Model model) {
        FixService.FixPanel panel = fixService.panel(user.id(), bugCard.id());
        if(!panel.canSubmit()) {
            throw new ForbiddenException("Передать исправление может исполнитель бага, пока баг в работе");
        }
        return fill(user, bugCard, panel, model, "bugs/fix");
    }

    private String verifyPage(CurrentUser user, BugCard bugCard, Model model) {
        FixService.FixPanel panel = fixService.panel(user.id(), bugCard.id());
        if(!panel.canVerify()) {
            throw new ForbiddenException("Проверку выполняет назначенный проверяющий, пока баг на проверке");
        }
        model.addAttribute("verdicts", Verdict.values());
        return fill(user, bugCard, panel, model, "bugs/verify");
    }

    private String fill(CurrentUser user, BugCard bugCard, FixService.FixPanel panel, Model model, String view) {
        model.addAttribute("card", bugCard);
        model.addAttribute("fix", panel);
        model.addAttribute("project", projectService.ref(user.id(), bugCard.projectId()));
        return view;
    }

    public record SubmitForm(
        long version,
        UUID reviewerId,
        @NotBlank(message = "Опишите, что исправлено") @Size(max = 4000, message = "Не длиннее 4000 символов") String description,
        @Size(max = 2000, message = "Слишком много ссылок") String links,
        @Size(max = 500, message = "Не длиннее 500 символов") String noLinkReason,
        @NotBlank(message = "Укажите сборку") @Size(max = 100, message = "Не длиннее 100 символов") String build,
        @NotBlank(message = "Укажите окружение") @Size(max = 500, message = "Не длиннее 500 символов") String environment,
        @NotBlank(message = "Напишите, как проверить") @Size(max = 4000, message = "Не длиннее 4000 символов") String instruction
    ) {
        FixService.SubmitCommand toCommand() {
            List<String> changeLinks = links == null ? List.of() : Arrays.stream(links.split("\\R"))
                                                                   .map(String::trim)
                                                                   .filter(line -> !line.isEmpty()).toList();
            String reason = noLinkReason == null || noLinkReason.isBlank() ? null : noLinkReason.trim();
            return new FixService.SubmitCommand(version, reviewerId, new FixDetails(description.trim(), changeLinks, reason, build.trim(), environment.trim(), instruction.trim()));
        }
    }

    public record VerifyForm(
            long version,
            @NotNull(message = "Выберите результат") Verdict verdict,
            @NotBlank(message = "Опишите, что получилось при проверке") @Size(max = 4000, message = "Не длиннее 4000 символов") String actualResult,
            UUID releaseId,
            @Size(max = 2000, message = "Не длиннее 2000 символов") String reason
            ) {
        FixService.VerifyCommand toCommand() {
            return new FixService.VerifyCommand(version, verdict, actualResult.trim(), releaseId, reason);
        }
    }
}
