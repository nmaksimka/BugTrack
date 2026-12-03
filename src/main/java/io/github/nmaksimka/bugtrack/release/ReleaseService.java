package io.github.nmaksimka.bugtrack.release;

import io.github.nmaksimka.bugtrack.bug.Bug;
import io.github.nmaksimka.bugtrack.bug.BugAccess;
import io.github.nmaksimka.bugtrack.bug.BugStatus;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.common.LocalTimes;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.Project;
import io.github.nmaksimka.bugtrack.project.ProjectRole;
import io.github.nmaksimka.bugtrack.project.ProjectService;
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

    public ReleaseService(ReleaseRepository releaseRepository, ProjectService projectService, BugAccess bugAccess, NotificationService notificationService) {
        this.releaseRepository = releaseRepository;
        this.projectService = projectService;
        this.bugAccess = bugAccess;
        this.notificationService = notificationService;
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
        return releaseRepository.save(release).getId();
    }

    @Transactional(readOnly = true)
    public ReleaseView view(UUID userId,UUID releaseId) {
        Release release = find(releaseId);
        Membership membership = projectService.requireMembership(userId, release.getProject().getId());
        List<ItemView> items = release.getItems().stream()
                .map(releaseItem -> new ItemView(releaseItem.getId(), releaseItem.getBug().getId(), releaseItem.getBug().getCode(), releaseItem.getBug().getTitle(),
                        releaseItem.getBug().getStatus(), releaseItem.isBlocksRelease(), releaseItem.isExcluded(),
                        releaseItem.getExclusionReason())).toList();
        return new ReleaseView(release.getId(), release.getProject().getId(), release.getVersion(),
                release.getDescription(), release.getPlannedDate(), release.getStatus(), LocalTimes.of(release.getReleasedAt()), items, release.findObstacles().size(),
                release.isReady(), canManage(membership) && release.getStatus() == ReleaseStatus.PLANNED);
    }

    @Transactional
    public void addBug(UUID userId, UUID releaseId, String bugCode, boolean blocksReleases) {
        Release release = find(releaseId);
        requireManager(userId, release.getProject().getId());
        Bug bug = bugAccess.findInProject(release.getProject(), bugCode);
        if(bug.getStatus() == BugStatus.REJECTED || bug.getStatus() == BugStatus.DUPLICATE) {
            throw new DomainException(bug.getCode() + " — «" + bug.getStatus().getTitle() + "», в релиз его не включить");
        }
        release.addBug(bug, blocksReleases);
    }

    @Transactional
    public void exclude(UUID userId, UUID releaseId, UUID itemId, String reason) {
        Release release = find(releaseId);
        requireManager(userId, release.getProject().getId());
        ReleaseItem item = release.getItems().stream()
                .filter(i -> i.getId().equals(itemId))
                .findFirst().orElseThrow(() -> new NotFoundException("Бага нет в составе релиза"));
        item.exclude(reason);
    }

    @Transactional
    public void release(UUID userId, UUID releaseId) {
        Release release = find(releaseId);
        Membership membership = requireManager(userId, release.getProject().getId());
        release.release();
        Project project = release.getProject();

        notificationService.notify(project.getActiveMemberships().stream().map(Membership::getUser).toList(),
                membership.getUser(), "Выпущен релиз " + release.getVersion() + " проекта " + project.getName(),
                "/releases/" + release.getId());
    }

    @Transactional
    public void cancel(UUID userId, UUID releaseId) {
        Release release = find(releaseId);
        requireManager(userId, release.getProject().getId());
        release.cancel();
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

    public record ReleaseList(List<ReleaseRow> releases, boolean canManage) {}

    public record ReleaseRow(UUID id, String version, String description, LocalDate plannedDate, ReleaseStatus status, long bugCount, int obstacles) {}

    public record ReleaseView(UUID id, UUID projectId, String version, String description, LocalDate plannedDate,
                              ReleaseStatus status, LocalDateTime releasedAt, List<ItemView> items, int obstacles, boolean ready, boolean canManage) {}

    public record ItemView(UUID id, UUID bugId, String code, String title, BugStatus status, boolean blocksRelease, boolean excluded, String exclusionReason) {}
}
