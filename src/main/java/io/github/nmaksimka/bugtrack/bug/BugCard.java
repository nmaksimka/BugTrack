package io.github.nmaksimka.bugtrack.bug;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record BugCard(
        UUID id,
        UUID projectId,
        String projectName,
        String code,
        String title,
        String description,
        String steps,
        String expected,
        String actual,
        String environment,
        BugStatus status,
        Priority priority,
        Severity severity,
        LocalDate deadline,
        boolean overdue,
        boolean returned,
        String author,
        String assignee,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        long version,
        List<FileView> files,
        List<CommentView> comments,
        List<HistoryView> history,
        List<TriageView> decisions,
        List<LinkView> links,
        Permissions can
) {

    public record FileView(UUID id, String name, long size, boolean image, String uploadedBy) {

        public String sizeText() {
            if (size < 1024) {
                return size + " Б";
            }
            if (size < 1024 * 1024) {
                return (size / 1024) + " КБ";
            }
            return String.format("%.1f МБ", size / (1024.0 * 1024));
        }
    }

    public record CommentView(String author, String text, boolean obstacle, LocalDateTime createdAt,
                              List<FileView> files) {
    }

    public record HistoryView(String author, String action, String oldValue, String newValue,
                              LocalDateTime createdAt) {
    }

    public record TriageView(String author, TriageDecision decision, String reason, LocalDateTime decidedAt) {
    }

    public record LinkView(UUID linkId, LinkType type, boolean outgoing, UUID bugId, String code, String title, BugStatus status, String relation) {
    }

    public record Permissions(boolean edit, boolean triage, boolean takeToWork, boolean link) {
    }
}
