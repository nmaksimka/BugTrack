package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.report.ReportService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Controller
public class ReportController {
    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final ReportService reportService;
    private final ProjectService projectService;

    public ReportController(ReportService reportService, ProjectService projectService) {
        this.reportService = reportService;
        this.projectService = projectService;
    }

    @GetMapping("/projects/{projectId}/report}")
    public String projectReport(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId, Model model) {
        model.addAttribute("project", projectService.ref(user.id(), projectId));
        model.addAttribute("report", reportService.projectReport(user.id(), projectId));
        return "projects/report";
    }

    @GetMapping("/projects/{projectId}/report.xlsx")
    public ResponseEntity<byte[]> projectWorkbook(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId) {
        ProjectService.ProjectRef projectRef = projectService.ref(user.id(), projectId);
        return file(projectRef.key() + "-bugs.xlsx", reportService.projectWorkbook(user.id(), projectId));
    }

    @GetMapping("/releases/{releaseId}/report.xlsx")
    public ResponseEntity<byte[]> releaseWorkbook(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID releaseId) {
        ReportService.ReleaseWorkbook workbook = reportService.projectReleaseWorkbook(user.id(), releaseId);
        return file(workbook.fileName(), workbook.content());
    }

    private static ResponseEntity<byte[]> file(String name, byte[] content) {
        return ResponseEntity.ok()
                .contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .body(content);
    }
}
