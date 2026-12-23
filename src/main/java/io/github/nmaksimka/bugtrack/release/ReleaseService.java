package io.github.nmaksimka.bugtrack.release;

import io.github.nmaksimka.bugtrack.bug.Bug;
import io.github.nmaksimka.bugtrack.bug.BugAccess;
import io.github.nmaksimka.bugtrack.bug.BugStatus;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.common.LocalTimes;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntry;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntryRepository;
import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.project.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class ReleaseService {
    private final ReleaseRepository releaseRepository;
    private final ProjectService projectService;
    private final BugAccess bugAccess;
    private final NotificationService notificationService;
    private final HistoryEntryRepository historyEntryRepository;
    private final ProjectHistoryRepository projectHistoryRepository;

    public ReleaseService(ReleaseRepository releaseRepository, ProjectService projectService, BugAccess bugAccess, NotificationService notificationService,
                          HistoryEntryRepository historyEntryRepository, ProjectHistoryRepository projectHistoryRepository) {
        this.releaseRepository = releaseRepository;
        this.projectService = projectService;
        this.bugAccess = bugAccess;
        this.notificationService = notificationService;
        this.historyEntryRepository = historyEntryRepository;
        this.projectHistoryRepository = projectHistoryRepository;
    }

    @Transactional(readOnly = true)
    public ReleaseList list(UUID userId, UUID projectId) {
        Membership membership = projectService.requireMembership(userId, projectId);
        List<ReleaseRow> rows = releaseRepository.findByProjectIdOrderByPlannedDateAsc(projectId).stream()
                .map(r -> new ReleaseRow(r.getId(), r.getVersion(), r.getDescription(),
                        r.getPlannedDate(), r.getStatus(), r.getItems().stream()
                        .filter(ReleaseItem::isIncluded).count(),
                        r.findObstacles().size()))
                .toList();
        return new ReleaseList(rows, canManage(membership));
    }

    @Transactional
    public UUID create(UUID userId, UUID projectId, String version, String description, LocalDate plannedDate) {
        Membership membership = requireManager(userId, projectId);
        if(plannedDate != null && plannedDate.isBefore(LocalDate.now())) {
            throw new DomainException("Дата релиза не может быть в прошлом");
        }
        boolean taken = releaseRepository.findByProjectIdOrderByPlannedDateAsc(projectId).stream()
                .anyMatch(r -> r.getVersion().equalsIgnoreCase(version.trim()));
        if(taken) {
            throw new DomainException("Релиз " + version.trim() + " уже есть");
        }
        Release release = new Release(membership.getProject(), version, blankToNull(description), plannedDate);
        releaseRepository.save(release);
        projectHistoryRepository.save(new ProjectHistoryEntry(membership.getProject(), membership, "Создан релиз", null, release.getVersion(), null));
        return release.getId();
    }

    @Transactional(readOnly = true)
    public ReleaseView view(UUID userId,UUID releaseId) {
        Release release = find(releaseId);
        Membership membership = projectService.requireMembership(userId, release.getProject().getId());
        List<ItemView> items = release.getItems().stream()
                .map(releaseItem -> new ItemView(releaseItem.getId(), releaseItem.getBug().getId(), releaseItem.getBug().getCode(), releaseItem.getBug().getTitle(),
                        releaseItem.getBug().getStatus(), releaseItem.isBlocksRelease(), releaseItem.isExcluded(),
                        releaseItem.getExclusionReason())).toList();
        List<Target> targets = releaseRepository.findByProjectIdOrderByPlannedDateAsc(release.getProject().getId()).stream()
                .filter(rel -> rel.getStatus() == ReleaseStatus.PLANNED)
                .filter(rel -> !rel.getId().equals(release.getId()))
                .map(rel -> new Target(rel.getId(), rel.getVersion())).toList();
        return new ReleaseView(release.getId(), release.getProject().getId(), release.getVersion(),
                release.getDescription(), release.getPlannedDate(), release.getStatus(), LocalTimes.of(release.getReleasedAt()), items, release.findObstacles().size(),
                release.isReady(), canManage(membership) && release.getStatus() == ReleaseStatus.PLANNED, targets);
    }

    @Transactional
    public void addBug(UUID userId, UUID releaseId, String bugCode, boolean blocksReleases) {
        Release release = find(releaseId);
        Membership me =  requireManager(userId, release.getProject().getId());
        Bug bug = bugAccess.findInProject(release.getProject(), bugCode);
        if(bug.getStatus() == BugStatus.REJECTED || bug.getStatus() == BugStatus.DUPLICATE) {
            throw new DomainException(bug.getCode() + " — «" + bug.getStatus().getTitle() + "», в релиз его не включить");
        }
        releaseRepository.requireAvailable(bug.getId(), release.getId());
        release.addBug(bug, blocksReleases);
        historyEntryRepository.save(new HistoryEntry(bug, me, "Добавлен в релиз", null, release.getVersion()));
    }

    @Transactional
    public void changeBlocking(UUID userId, UUID releaseId, UUID itemId, boolean blocksRelease) {
        Release release = find(releaseId);
        Membership me = requireManager(userId, release.getProject().getId());
        ReleaseItem item = release.getItems().stream()
                .filter(i -> i.getId().equals(itemId))
                .findFirst().orElseThrow(() -> new NotFoundException("Бага нет в составе релиза"));
        boolean before = item.isBlocksRelease();
        item.changeBlocksRelease(blocksRelease);
        if (before != blocksRelease) {
            historyEntryRepository.save(new HistoryEntry(item.getBug(), me, "Блокировка релиза " + release.getVersion(),
                    before ? "Да" : "Нет", blocksRelease ? "Да" : "Нет"));
        }
    }

    @Transactional
    public void exclude(UUID userId, UUID releaseId, UUID itemId, String reason) {
        Release release = find(releaseId);
        Membership me = requireManager(userId, release.getProject().getId());
        ReleaseItem item = release.getItems().stream()
                .filter(i -> i.getId().equals(itemId))
                .findFirst().orElseThrow(() -> new NotFoundException("Бага нет в составе релиза"));
        item.exclude(reason);
        historyEntryRepository.save(new HistoryEntry(item.getBug(), me, "Исключен из релиза", release.getVersion(), reason.trim()));
    }

    @Transactional
    public void move(UUID userId, UUID releaseId, UUID itemId, UUID targetId, String reason) {
        Release release = find(releaseId);
        Membership me = requireManager(userId, release.getProject().getId());
        Release target = find(targetId);
        if(target.getId().equals(release.getId()) || !target.getProject().getId().equals(release.getProject().getId())
        || target.getStatus() != ReleaseStatus.PLANNED) {
            throw new DomainException("Перенести можно только в другой планируемый релиз этого проекта");
        }
        ReleaseItem item = release.getItems().stream()
                .filter(i -> i.getId().equals(itemId))
                .findFirst().orElseThrow(() -> new NotFoundException("Такого бага нет с составе релиза"));
        if (!item.isIncluded()) {
            throw new DomainException("Баг уже исключён из релиза");
        }
        releaseRepository.requireAvailable(item.getBug().getId(), release.getId());
        item.moveTo(target, reason);
        historyEntryRepository.save(new HistoryEntry(item.getBug(), me, "Перенесён в другой релиз", release.getVersion(), target.getVersion()));

    }

    @Transactional
    public void release(UUID userId, UUID releaseId) {
        Release release = find(releaseId);
        Membership membership = requireManager(userId, release.getProject().getId());
        release.release();
        Project project = release.getProject();
        for(ReleaseItem item : release.getItems()) {
            if(item.isIncluded()) {
                historyEntryRepository.save(new HistoryEntry(item.getBug(), membership, "Вышел в релизе", null, release.getVersion()));
            }
        }

        projectHistoryRepository.save(new ProjectHistoryEntry(project, membership, "Выпущен релиз", null, release.getVersion(), null));

        notificationService.notify(project.getActiveMemberships().stream().map(Membership::getUser).toList(),
                membership.getUser(), "Выпущен релиз " + release.getVersion() + " проекта " + project.getName(),
                "/releases/" + release.getId());
    }

    @Transactional
    public void cancel(UUID userId, UUID releaseId) {
        Release release = find(releaseId);
        Membership me = requireManager(userId, release.getProject().getId());
        release.cancel();
        projectHistoryRepository.save(new ProjectHistoryEntry(release.getProject(), me, "Отменён релиз", null, release.getVersion(), null));
    }

    private static boolean canManage(Membership membership) {
        return membership.hasAny(ProjectRole.MANAGER, ProjectRole.TEAM_LEAD);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Release find(UUID releaseId) {
        return releaseRepository.findById(releaseId).orElseThrow(() -> new NotFoundException("Релиз не найден"));
    }

    private Membership requireManager(UUID userId, UUID projectId) {
        Membership me = projectService.requireMembership(userId, projectId);
        if(!canManage(me)) {
            throw new ForbiddenException("Релизами управляют руководитель проекта и тим лид");
        }
        return me;
    }

    public record Target(UUID id, String version) {}

    public record ReleaseList(List<ReleaseRow> releases, boolean canManage) {}

    public record ReleaseRow(UUID id, String version, String description, LocalDate plannedDate, ReleaseStatus status, long bugCount, int obstacles) {}

    public record ReleaseView(UUID id, UUID projectId, String version, String description, LocalDate plannedDate,
                              ReleaseStatus status, LocalDateTime releasedAt, List<ItemView> items, int obstacles, boolean ready, boolean canManage, List<Target> targets) {}

    public record ItemView(UUID id, UUID bugId, String code, String title, BugStatus status, boolean blocksRelease, boolean excluded, String exclusionReason) {}
}
