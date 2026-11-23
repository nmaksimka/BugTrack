package io.github.nmaksimka.bugtrack.bug;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.Project;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class BugAccess {

    private final BugRepository bugs;
    private final ProjectService projects;

    public BugAccess(BugRepository bugs, ProjectService projects) {
        this.bugs = bugs;
        this.projects = projects;
    }

    public Access require(UUID userId, UUID bugId) {
        Bug bug = bugs.findWithProject(bugId).orElseThrow(() -> new NotFoundException("Баг не найден"));
        Membership me = projects.requireMembership(userId, bug.getProject().getId());
        return new Access(bug, me);
    }

    public Bug findInProject(Project project, String code) {
        String digits = code == null ? "" : code.trim().replaceFirst("^[A-Za-z]{2,10}-", "");
        if (!digits.matches("\\d{1,9}")) {
            throw new DomainException("Укажите номер бага, например " + project.getKey() + "-12");
        }
        return bugs.findByProjectIdAndNumber(project.getId(), Integer.parseInt(digits))
                .orElseThrow(() -> new DomainException("Бага " + project.getKey() + "-" + digits + " нет в проекте"));
    }

    public record Access(Bug bug, Membership me) {
    }
}
