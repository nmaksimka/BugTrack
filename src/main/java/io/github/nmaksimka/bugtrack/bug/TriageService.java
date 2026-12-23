package io.github.nmaksimka.bugtrack.bug;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntry;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntryRepository;
import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.MembershipRepository;
import io.github.nmaksimka.bugtrack.project.ProjectRole;
import io.github.nmaksimka.bugtrack.release.Release;
import io.github.nmaksimka.bugtrack.release.ReleaseRepository;
import io.github.nmaksimka.bugtrack.release.ReleaseStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
public class TriageService {

    private final BugAccess access;
    private final BugRepository bugs;
    private final BugLinkRepository links;
    private final TriageRepository triages;
    private final MembershipRepository memberships;
    private final HistoryEntryRepository history;
    private final NotificationService notifications;
    private final ReleaseRepository releases;

    public TriageService(BugAccess access, BugRepository bugs, BugLinkRepository links,
                         TriageRepository triages, MembershipRepository memberships,
                         HistoryEntryRepository history, NotificationService notifications,
                         ReleaseRepository releases) {
        this.access = access;
        this.bugs = bugs;
        this.links = links;
        this.triages = triages;
        this.memberships = memberships;
        this.history = history;
        this.notifications = notifications;
        this.releases = releases;
    }

    @Transactional(readOnly = true)
    public List<Developer> developers(UUID userId, UUID bugId) {
        Bug bug = access.require(userId, bugId).bug();
        return bug.getProject().getActiveMemberships().stream()
                .filter(m -> m.has(ProjectRole.DEVELOPER))
                .map(m -> new Developer(m.getId(), m.getUser().getName()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ReleaseOption> plannedReleases(UUID userId, UUID bugId) {
        Bug bug = access.require(userId, bugId).bug();
        return releases.findByProjectIdOrderByPlannedDateAsc(bug.getProject().getId()).stream()
                .filter(rel -> rel.getStatus() == ReleaseStatus.PLANNED)
                .map(rel -> new ReleaseOption(rel.getId(), rel.getVersion())).toList();
    }

    @Transactional
    public void decide(UUID userId, UUID bugId, TriageCommand command) {
        BugAccess.Access a = access.require(userId, bugId);
        Bug bug = a.bug();
        Membership me = a.me();
        if (!me.hasAny(ProjectRole.TEAM_LEAD, ProjectRole.MANAGER)) {
            throw new ForbiddenException("Триаж проводит тимлид или руководитель проекта");
        }
        bug.requireVersion(command.version());
        String before = bug.getStatus().getTitle();
        String after = switch (command.decision()) {
            case ACCEPTED -> accept(bug, me, command);
            case NEEDS_INFO -> requestClarification(bug, me, command);
            case DUPLICATE -> markDuplicate(bug, command);
            case REJECTED -> reject(bug, command);
        };
        triages.save(new Triage(bug, command.decision(), blankToNull(command.reason()), me));
        history.save(new HistoryEntry(bug, me, "Триаж: " + command.decision().getTitle().toLowerCase(), before, after));
        bugs.saveAndFlush(bug);
    }

    private String accept(Bug bug, Membership me, TriageCommand command) {
        if (command.priority() == null || command.severity() == null) {
            throw new DomainException("Укажите приоритет и серьёзность");
        }
        if (command.deadline() != null && command.deadline().isBefore(LocalDate.now())) {
            throw new DomainException("Срок не может быть в прошлом");
        }
        Membership assignee = command.assigneeId() == null ? null : developer(bug, command.assigneeId());
        bug.accept(command.priority(), command.severity(), command.deadline(), assignee);
        String target = "";
        if(command.releaseId() != null) {
            Release release = releases.findById(command.releaseId()).filter(rel -> rel.getProject().getId().equals(bug.getProject().getId()))
                    .filter(rel -> rel.getStatus() == ReleaseStatus.PLANNED)
                    .orElseThrow(() -> new DomainException("Выберите планируемый релиз этого проекта"));
            if(!release.contains(bug)) {
                releases.requireAvailable(bug.getId(), release.getId());
                release.addBug(bug, false);
            }
            target = " · релиз " + release.getVersion();
        }
        if (assignee == null) {
            notifications.notify(bug.getProject().getActiveMemberships().stream()
                            .filter(m -> m.has(ProjectRole.DEVELOPER)).map(Membership::getUser).toList(),
                    me.getUser(), "Новый баг доступен для работы " + bug.getCode() + ": " + bug.getTitle(), BugService.link(bug));
            return bug.getStatus().getTitle() + " · без исполнителя" + target;
        }
        notifications.notify(List.of(assignee.getUser()), me.getUser(),
                "Вам назначен баг " + bug.getCode() + ": " + bug.getTitle(), BugService.link(bug));
        return bug.getStatus().getTitle() + " · " + assignee.getUser().getName() + target;
    }

    private String requestClarification(Bug bug, Membership me, TriageCommand command) {
        requireReason(command, "Напишите, что нужно уточнить автору");
        bug.requestClarification();
        notifications.notify(List.of(bug.getAuthor().getUser()), me.getUser(),
                "Нужно уточнить баг " + bug.getCode() + ": " + command.reason().trim(), BugService.link(bug));
        return bug.getStatus().getTitle();
    }

    private String markDuplicate(Bug bug, TriageCommand command) {
        Bug original = access.findInProject(bug.getProject(), command.duplicateOf());
        if (original.getStatus() == BugStatus.DUPLICATE) {
            throw new DomainException(original.getCode() + " сам отмечен дубликатом — укажите исходный баг");
        }
        BugLink link = new BugLink(bug, original, LinkType.DUPLICATE);
        bug.markDuplicate();
        links.save(link);
        return bug.getStatus().getTitle() + " · " + original.getCode();
    }

    private String reject(Bug bug, TriageCommand command) {
        requireReason(command, "Укажите причину отклонения");
        bug.reject();
        return bug.getStatus().getTitle();
    }

    private Membership developer(Bug bug, UUID membershipId) {
        return memberships.findById(membershipId)
                .filter(m -> m.getProject().getId().equals(bug.getProject().getId()))
                .filter(m -> m.has(ProjectRole.DEVELOPER))
                .orElseThrow(() -> new DomainException("Исполнителем может быть только разработчик проекта"));
    }

    private static void requireReason(TriageCommand command, String message) {
        if (command.reason() == null || command.reason().isBlank()) {
            throw new DomainException(message);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record TriageCommand(long version, TriageDecision decision, Priority priority, Severity severity,
                                LocalDate deadline, UUID assigneeId, UUID releaseId, String duplicateOf, String reason) {
    }

    public record ReleaseOption(UUID id, String version) {
    }

    public record Developer(UUID membershipId, String name) {
    }
}
