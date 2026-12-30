package io.github.nmaksimka.bugtrack.bug;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntry;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntryRepository;
import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.MembershipRepository;
import io.github.nmaksimka.bugtrack.project.ProjectRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class PlanService {
    private final BugAccess bugAccess;
    private final BugRepository bugRepository;
    private final MembershipRepository membershipRepository;
    private final HistoryEntryRepository historyEntryRepository;
    private final NotificationService notificationService;

    public PlanService(BugAccess access, BugRepository bugRepository, MembershipRepository membershipRepository,
                       HistoryEntryRepository historyEntryRepository, NotificationService notificationService) {
        this.bugAccess = access;
        this.bugRepository = bugRepository;
        this.membershipRepository = membershipRepository;
        this.historyEntryRepository = historyEntryRepository;
        this.notificationService = notificationService;
    }

    @Transactional(readOnly = true)
    public boolean canPlan(UUID userId, UUID bugId) {
        BugAccess.Access access = bugAccess.require(userId, bugId);
        return !access.bug().getStatus().isFinal() && access.bug().getStatus() != BugStatus.NEW
                && access.bug().getStatus() != BugStatus.NEEDS_INFO
                && access.me().hasAny(ProjectRole.TEAM_LEAD, ProjectRole.MANAGER);
    }

    @Transactional
    public void change(UUID userId, UUID bugId, PlanCommand planCommand) {
        BugAccess.Access access = bugAccess.require(userId, bugId);
        Bug bug = access.bug();
        Membership me = access.me();
        if(!me.hasAny(ProjectRole.TEAM_LEAD, ProjectRole.MANAGER)) {
            throw new ForbiddenException("План могут менять только тимлид или руководитель проекта");
        }
        bug.requireVersion(planCommand.version());
        if(planCommand.priority() == null) {
            throw new DomainException("Укажите приоритет");
        }
        if(planCommand.deadline() != null && planCommand.deadline().isBefore(LocalDate.now()) &&
                !planCommand.deadline().equals(bug.getDeadline())) {
            throw new DomainException("Срок не может быть в прошлом");
        }
        String before = describe(bug);
        bug.changePlan(planCommand.priority(), planCommand.deadline());
        Membership oldAssignee = bug.getAssignee();
        if (planCommand.clear() && oldAssignee != null) {
            bug.assign(null);
            notificationService.notify(bug.getProject().getActiveMemberships().stream()
                            .filter(m -> m.has(ProjectRole.DEVELOPER)).map(Membership::getUser).toList(),
                    me.getUser(), "Баг доступен для работы " + bug.getCode(), BugService.link(bug));
        } else if(planCommand.assigneeId() != null && (oldAssignee == null || !Objects.equals(oldAssignee.getId(), planCommand.assigneeId()))) {
            Membership developer = membershipRepository.findById(planCommand.assigneeId())
                    .filter(Membership::isActive)
                    .filter(membership -> membership.getProject().getId().equals(bug.getProject().getId()))
                    .filter(membership -> membership.has(ProjectRole.DEVELOPER))
                    .orElseThrow(() -> new DomainException("Исполнителем может быть только разработчик проекта"));
            bug.assign(developer);
            notificationService.notify(List.of(developer.getUser()), me.getUser(), "Вам назначен баг " + bug.getCode() + ": " + bug.getTitle(), "/bugs/" + bug.getId());
        }
        String after = describe(bug);
        if(!Objects.equals(before, after)) {
            historyEntryRepository.save(new HistoryEntry(bug, me, "План изменён" , before, after));
        }
        bugRepository.saveAndFlush(bug);
    }

    private static String describe(Bug bug) {
        return bug.getPriority().getTitle() + " . "
                + (bug.getDeadline() == null ? "без срока" : "до " + bug.getDeadline()) + " . "
                + (bug.getAssignee() == null ? "без исполнителя" :
        bug.getAssignee().getUser().getName());
    }

    public record PlanCommand(long version, Priority priority, LocalDate deadline, UUID assigneeId, boolean clear) {}
}
