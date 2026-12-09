package io.github.nmaksimka.bugtrack.report;

import io.github.nmaksimka.bugtrack.bug.*;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import io.github.nmaksimka.bugtrack.project.Project;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.release.Release;
import io.github.nmaksimka.bugtrack.release.ReleaseItem;
import io.github.nmaksimka.bugtrack.release.ReleaseRepository;
import io.github.nmaksimka.bugtrack.release.ReleaseStatus;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Service
public class ReportService {
    private static final List<String> BUG_COLUMNS =
            List.of("Номер", "Заголовок", "Статус", "Приоритет", "Серьезность", "Исполнитель", "Срок", "Просрочен");

    private final ProjectService projectService;
    private final BugRepository bugRepository;
    private final ReleaseRepository releaseRepository;

    public ReportService(ProjectService projectService, BugRepository bugRepository, ReleaseRepository releaseRepository) {
        this.projectService = projectService;
        this.bugRepository = bugRepository;
        this.releaseRepository = releaseRepository;
    }

    @Transactional(readOnly = true)
    public ProjectReport projectReport(UUID userId, UUID projectId) {
        Project project = projectService.requireMembership(userId, projectId).getProject();
        LocalDate today = LocalDate.now();
        List<Bug> all = bugRepository.findByProjectIdOrderByNumberAsc(projectId);
        Map<BugStatus, Long> byStatus = new EnumMap<>(BugStatus.class);
        Map<Priority, Long> byPriority = new EnumMap<>(Priority.class);
        for (BugStatus status : BugStatus.values()) {
            byStatus.put(status, 0L);
        }
        for (Priority priority : Priority.values()) {
            byPriority.put(priority, 0L);
        }
        long open = 0;
        long overdue = 0;
        for (Bug bug : all) {
            byStatus.merge(bug.getStatus(), 1L, Long::sum);
            if (!bug.getStatus().isFinal()) {
                open++;
                byPriority.merge(bug.getPriority(), 1L, Long::sum);
            }
            if (bug.isOverdue(today)) {
                overdue++;
            }
        }
        List<ReleaseLine> releaseLines = releaseRepository.findByProjectIdOrderByPlannedDateAsc(projectId).stream()
                .map(release -> new ReleaseLine(release.getId(), release.getVersion(), release.getStatus(), release.getPlannedDate(),
                        release.getItems()
                                .stream().filter(ReleaseItem::isIncluded).count(),
                        release.findObstacles().size()))
                .toList();
        return new ProjectReport(project.getName(), project.getDeadline(), all.size(), open, overdue, byStatus, byPriority, releaseLines);
    }

    @Transactional(readOnly = true)
    public byte[] projectWorkbook(UUID userId, UUID projectId) {
        projectService.requireMembership(userId, projectId);
        LocalDate today = LocalDate.now();
        try (XSSFWorkbook xssfWorkbook = new XSSFWorkbook()) {
            Sheet sheet = xssfWorkbook.createSheet("Баги");
            header(sheet, 0, BUG_COLUMNS);
            int rowIndex = 1;
            for (Bug bug : bugRepository.findByProjectIdOrderByNumberAsc(projectId)) {
                bugRow(sheet.createRow(rowIndex++), bug, today);
            }
            return write(xssfWorkbook, sheet, BUG_COLUMNS.size());
        } catch (IOException err) {
            throw new UncheckedIOException(err);
        }
    }

    @Transactional(readOnly = true)
    public ReleaseWorkbook projectReleaseWorkbook(UUID userId, UUID releaseId) {
        Release release = releaseRepository.findById(releaseId).orElseThrow(() -> new NotFoundException("Релиз не найден"));
        projectService.requireMembership(userId, release.getProject().getId());
        LocalDate today = LocalDate.now();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Релиз " + release.getVersion() + " · "  + release.getStatus().getTitle());
            sheet.createRow(0).createCell(0).setCellValue("Релиз " + release.getVersion() + " · " + release.getStatus().getTitle());
            Row dates = sheet.createRow(1);
            dates.createCell(0).setCellValue("Плановая дата");
            dates.createCell(1).setCellValue(release.getPlannedDate() == null ? "-" : release.getPlannedDate().toString());
            dates.createCell(2).setCellValue("Выпущен");
            dates.createCell(3).setCellValue(release.getReleasedAt() == null ? "-" : release.getReleasedAt().atZone(ZoneId.systemDefault()).toLocalDate().toString());
            List<String> columns = new ArrayList<>(BUG_COLUMNS);
            columns.add("Блокирует выпуск");
            columns.add("Исключён");
            header(sheet, 3, columns);
            int rowIndex = 4;
            for(ReleaseItem item : release.getItems()) {
                Row row = sheet.createRow(rowIndex++);
                bugRow(row, item.getBug(), today);
                row.createCell(BUG_COLUMNS.size()).setCellValue(item.isIncluded() ? "да" : "нет");
                row.createCell(BUG_COLUMNS.size() + 1).setCellValue(item.isExcluded() ? item.getExclusionReason() : "");
            }
            return new ReleaseWorkbook("release-" + release.getVersion() + ".xlsx", write(workbook, sheet, columns.size()));
        } catch (IOException err) {
            throw new UncheckedIOException(err);
        }
    }

    private static void header(Sheet sheet, int rowIndex, List<String> columns) {
        Row row = sheet.createRow(rowIndex);
        for (int i = 0; i < columns.size(); i++) {
            row.createCell(i).setCellValue(columns.get(i));
        }
    }

    private static void bugRow(Row row, Bug bug, LocalDate today) {
        row.createCell(0).setCellValue(bug.getCode());
        row.createCell(1).setCellValue(bug.getTitle());
        row.createCell(2).setCellValue(bug.getStatus().getTitle());
        row.createCell(3).setCellValue(bug.getPriority().getTitle());
        row.createCell(4).setCellValue(bug.getSeverity().getTitle());
        row.createCell(5).setCellValue(bug.getAssignee() == null ? "" : bug.getAssignee().getUser().getName());
        row.createCell(6).setCellValue(bug.getDeadline() == null ? "" : bug.getDeadline().toString());
        row.createCell(7).setCellValue(bug.isOverdue(today) ? "да" : "");
    }

    private static byte[] write(XSSFWorkbook workbook, Sheet sheet, int columns) throws IOException {
        for (int i = 0; i < columns; i++) {
            sheet.autoSizeColumn(i);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        workbook.write(out);
        return out.toByteArray();
    }

    public record ProjectReport(String projectName, LocalDate deadline, long total, long open, long overdue,
                                Map<BugStatus, Long> byStatus, Map<Priority, Long> byPriority,
                                List<ReleaseLine> releases) {
    }

    public record ReleaseLine(UUID id, String version, ReleaseStatus status, LocalDate plannedDate,
                              long bugs, int obstacles) {
    }

    public record ReleaseWorkbook(String fileName, byte[] content) {
    }
}
