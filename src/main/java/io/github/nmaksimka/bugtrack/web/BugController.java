package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.bug.*;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.fix.FixService;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.Resource;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Controller
public class BugController {

    private static final Set<BugStatus> OPEN_STATUSES = EnumSet.complementOf(
            EnumSet.of(BugStatus.CLOSED, BugStatus.REJECTED, BugStatus.DUPLICATE));

    private final BugService bugService;
    private final ProjectService projectService;
    private final FixService fixService;
    private final PlanService planService;
    private final TriageService triageService;

    public BugController(BugService bugService, ProjectService projectService, FixService fixService, PlanService planService, TriageService triageService) {
        this.bugService = bugService;
        this.projectService = projectService;
        this.fixService = fixService;
        this.planService = planService;
        this.triageService = triageService;
    }

    @GetMapping("/projects/{projectId}/bugs")
    public String list(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId,
                       @RequestParam(defaultValue = "") String q,
                       @RequestParam(defaultValue = "open") String status,
                       @RequestParam(required = false) Priority priority,
                       @RequestParam(defaultValue = "") String assignee,
                       @RequestParam(defaultValue = "0") int page,
                       Model model) {
        ProjectService.ProjectRef project = projectService.ref(user.id(), projectId);
        UUID assigneeId = switch (assignee) {
            case "" -> null;
            case "me" -> project.myMembershipId();
            default -> parseUuid(assignee);
        };
        BugFilter filter = new BugFilter(q, statuses(status), priority, assigneeId);
        Page<BugRow> bugs = bugService.list(user.id(), projectId, filter, page);
        model.addAttribute("project", project);
        model.addAttribute("bugs", bugs);
        model.addAttribute("q", q);
        model.addAttribute("status", status);
        model.addAttribute("priority", priority);
        model.addAttribute("assignee", assignee);
        model.addAttribute("statuses", BugStatus.values());
        model.addAttribute("priorities", Priority.values());
        return "bugs/list";
    }

    @GetMapping("/projects/{projectId}/board")
    public String board(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId, Model model) {
        model.addAttribute("project", projectService.ref(user.id(), projectId));
        Map<BugStatus, List<BugRow>> columns = bugService.board(user.id(), projectId);
        model.addAttribute("columns", columns);
        return "bugs/board";
    }

    @GetMapping("/projects/{projectId}/bugs/new")
    public String newBug(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId, Model model) {
        model.addAttribute("form", new BugForm("", "", "", "", "", "", Priority.MEDIUM, Severity.MAJOR));
        return formPage(user, projectId, null, model);
    }

    @PostMapping("/projects/{projectId}/bugs")
    public String create(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId,
                         @Valid @ModelAttribute("form") BugForm form, BindingResult binding,
                         @RequestParam(name = "files", required = false) List<MultipartFile> files,
                         Model model, RedirectAttributes redirect) {
        if (form.priority() == null) {
            binding.rejectValue("priority", "required", "Выберите приоритет");
        }
        if (form.severity() == null) {
            binding.rejectValue("severity", "required", "Выберите серьёзность");
        }
        if (binding.hasErrors()) {
            return formPage(user, projectId, null, model);
        }
        try {
            UUID bugId = bugService.create(user.id(), projectId, form.toDescription(), form.priority(),
                    form.severity(), files);
            redirect.addFlashAttribute("createdBugId", bugId);
            return "redirect:/projects/" + projectId + "/bugs";
        } catch (DomainException e) {
            model.addAttribute("error", e.getMessage());
            return formPage(user, projectId, null, model);
        }
    }

    @GetMapping("/bugs/{bugId}")
    public String card(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId, Model model) {
        BugCard card = bugService.card(user.id(), bugId);
        model.addAttribute("card", card);
        model.addAttribute("project", projectService.ref(user.id(), card.projectId()));
        model.addAttribute("canEditLinks", bugService.canEditLinks(user.id(), bugId));
        model.addAttribute("linkTypes", EnumSet.complementOf(EnumSet.of(LinkType.DUPLICATE)));
        model.addAttribute("fix", fixService.panel(user.id(), bugId));
        boolean canPlan = planService.canPlan(user.id(), bugId);
        model.addAttribute("canPlan", canPlan);
        if(canPlan) {
            model.addAttribute("developers", triageService.developers(user.id(), bugId));
            model.addAttribute("priorities", Priority.values());
        }
        return "bugs/card";
    }

    @GetMapping("/bugs/{bugId}/edit")
    public String editForm(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId, Model model) {
        BugCard card = bugService.card(user.id(), bugId);
        if (!card.can().edit()) {
            throw new DomainException("Изменить описание может только автор, пока баг не принят");
        }
        BugDescription d = bugService.description(user.id(), bugId);
        model.addAttribute("form", new BugForm(d.title(), d.description(), d.steps(), d.expected(), d.actual(),
                d.environment(), card.priority(), card.severity()));
        model.addAttribute("version", card.version());
        return formPage(user, card.projectId(), card, model);
    }

    @PostMapping("/bugs/{bugId}/edit")
    public String edit(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                       @RequestParam long version, @Valid @ModelAttribute("form") BugForm form,
                       BindingResult binding, @RequestParam(name = "files", required = false) List<MultipartFile> files,
                       @RequestParam(name = "removeFiles", required = false) Set<UUID> removeFiles,
                       Model model, RedirectAttributes redirect) {
        if (binding.hasErrors()) {
            BugCard card = bugService.card(user.id(), bugId);
            model.addAttribute("version", version);
            return formPage(user, card.projectId(), card, model);
        }
        try {
            bugService.edit(user.id(), bugId, version, form.toDescription(), files, removeFiles);
            redirect.addFlashAttribute("success", "Описание обновлено");
            return "redirect:/bugs/" + bugId;
        } catch (DomainException e) {
            BugCard card = bugService.card(user.id(), bugId);
            model.addAttribute("error", e.getMessage());
            model.addAttribute("version", version);
            return formPage(user, card.projectId(), card, model);
        }
    }

    @PostMapping("/bugs/{bugId}/take")
    public String take(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                       @RequestParam long version, RedirectAttributes redirect) {
        return act(bugId, redirect, () -> bugService.takeToWork(user.id(), bugId, version), "Баг взят в работу");
    }

    @PostMapping("/bugs/{bugId}/comments")
    public String comment(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                          @RequestParam(defaultValue = "") String text,
                          @RequestParam(name = "files", required = false) List<MultipartFile> files,
                          RedirectAttributes redirect) {
        if (text.length() > 5000) {
            redirect.addFlashAttribute("error", "Комментарий не длиннее 5000 символов");
            return "redirect:/bugs/" + bugId;
        }
        return act(bugId, redirect, () -> bugService.comment(user.id(), bugId, text, files), "Комментарий добавлен");
    }

    @PostMapping("/bugs/{bugId}/links/{linkId}")
    public String updateLink(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                             @PathVariable UUID linkId, @RequestParam LinkType type,
                             @RequestParam(defaultValue = "false") boolean remove, RedirectAttributes redirect) {
        return act(bugId, redirect, () -> bugService.updateLink(user.id(), bugId, linkId, type, remove),
                remove ? "Связь удалена" : "Связь изменена");
    }

    @PostMapping("/bugs/{bugId}/links")
    public String link(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID bugId,
                       @RequestParam LinkType type, @RequestParam(defaultValue = "") String target,
                       RedirectAttributes redirect) {
        return act(bugId, redirect, () -> bugService.link(user.id(), bugId, type, target), "Связь добавлена");
    }

    @GetMapping("/attachments/{attachmentId}")
    public ResponseEntity<Resource> download(@AuthenticationPrincipal CurrentUser user,
                                             @PathVariable UUID attachmentId) {
        BugService.DownloadedFile file = bugService.download(user.id(), attachmentId);
        boolean image = file.contentType().startsWith("image/");
        ContentDisposition disposition = (image ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(file.name(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.size())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(file.content());
    }

    static String act(UUID bugId, RedirectAttributes redirect, Runnable action, String success) {
        try {
            action.run();
            redirect.addFlashAttribute("success", success);
        } catch (DomainException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/bugs/" + bugId;
    }

    private String formPage(CurrentUser user, UUID projectId, BugCard editing, Model model) {
        model.addAttribute("project", projectService.ref(user.id(), projectId));
        model.addAttribute("editing", editing);
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("severities", Severity.values());
        return "bugs/form";
    }

    private static Set<BugStatus> statuses(String status) {
        return switch (status) {
            case "open" -> OPEN_STATUSES;
            case "all" -> Set.of();
            default -> {
                try {
                    yield Set.of(BugStatus.valueOf(status));
                } catch (IllegalArgumentException e) {
                    yield OPEN_STATUSES;
                }
            }
        };
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public record BugForm(
            @NotBlank(message = "Укажите заголовок") @Size(max = 200, message = "Не длиннее 200 символов") String title,
            @Size(max = 5000, message = "Не длиннее 5000 символов") String description,
            @NotBlank(message = "Опишите шаги воспроизведения") @Size(max = 5000, message = "Не длиннее 5000 символов") String steps,
            @NotBlank(message = "Укажите ожидаемый результат") @Size(max = 2000, message = "Не длиннее 2000 символов") String expected,
            @NotBlank(message = "Укажите фактический результат") @Size(max = 2000, message = "Не длиннее 2000 символов") String actual,
            @NotBlank(message = "Укажите окружение") @Size(max = 500, message = "Не длиннее 500 символов") String environment,
            Priority priority,
            Severity severity
    ) {

        BugDescription toDescription() {
            return new BugDescription(title.trim(), description == null || description.isBlank() ? null : description.trim(),
                    steps.trim(), expected.trim(), actual.trim(), environment.trim());
        }
    }
}
