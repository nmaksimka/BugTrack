package io.github.nmaksimka.bugtrack.bug;

import java.time.LocalDate;
import java.util.UUID;

public record BugRow(UUID id, String code, String title, BugStatus status, Priority priority, Severity severity,
                     String assignee, LocalDate deadline, boolean overdue, boolean returned) {

    public static BugRow of(Bug bug, LocalDate today) {
        return new BugRow(bug.getId(), bug.getCode(), bug.getTitle(), bug.getStatus(), bug.getPriority(),
                bug.getSeverity(), bug.getAssignee() == null ? null : bug.getAssignee().getUser().getName(),
                bug.getDeadline(), bug.isOverdue(today), bug.isReturned());
    }
}
