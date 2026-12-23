package io.github.nmaksimka.bugtrack.bug;

import io.github.nmaksimka.bugtrack.fix.FixAttemptRepository;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.project.ProjectRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
public class TaskService {
    private final BugRepository bugRepository;
    private final FixAttemptRepository fixAttemptRepository;
    private final ProjectService projectService;
    private static final Set<BugStatus> FINAL_STATUSES = EnumSet.of(BugStatus.CLOSED, BugStatus.REJECTED, BugStatus.DUPLICATE);

    public TaskService(BugRepository bugRepository, FixAttemptRepository attempts, ProjectService projectService) {
        this.bugRepository = bugRepository;
        this.fixAttemptRepository = attempts;
        this.projectService = projectService;
    }

    @Transactional(readOnly = true)
    public MyTasks myTasks(UUID userId, UUID projectId) {
        Membership me = projectService.requireMembership(userId, projectId);
        LocalDate today = LocalDate.now();
        List<BugRow> assigned = bugRepository.findAssigned(projectId, me.getId(), FINAL_STATUSES).stream()
                .map(bug -> BugRow.of(bug, today))
                .toList();
        List<BugRow> toReview = !me.has(ProjectRole.TESTER) ? List.of() :
                fixAttemptRepository.findWaitingFor(projectId, me.getId(), BugStatus.IN_REVIEW).stream()
                .map(attempt -> BugRow.of(attempt.getBug(), today))
                .toList();
        return new MyTasks(assigned, toReview);
    }

    public record MyTasks(List<BugRow> assigned, List<BugRow> toReview) {}
}
