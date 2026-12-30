package io.github.nmaksimka.bugtrack.project;

import io.github.nmaksimka.bugtrack.bug.BugRepository;
import io.github.nmaksimka.bugtrack.bug.BugStatus;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.common.LocalTimes;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import io.github.nmaksimka.bugtrack.user.User;
import io.github.nmaksimka.bugtrack.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ProjectService {

    private static final Set<BugStatus> FINAL_STATUSES =
            EnumSet.of(BugStatus.CLOSED, BugStatus.REJECTED, BugStatus.DUPLICATE);

    private final ProjectRepository projects;
    private final MembershipRepository memberships;
    private final ProjectHistoryRepository history;
    private final UserRepository users;
    private final BugRepository bugs;

    public ProjectService(ProjectRepository projects, MembershipRepository memberships,
                          ProjectHistoryRepository history, UserRepository users, BugRepository bugs) {
        this.projects = projects;
        this.memberships = memberships;
        this.history = history;
        this.users = users;
        this.bugs = bugs;
    }

    @Transactional(readOnly = true)
    public List<ProjectSummary> listForUser(UUID userId) {
        return memberships.findActiveByUser(userId).stream()
                .map(m -> new ProjectSummary(
                        m.getProject().getId(),
                        m.getProject().getName(),
                        m.getProject().getKey(),
                        m.getProject().getDeadline(),
                        bugs.countOpen(m.getProject().getId(), FINAL_STATUSES),
                        m.getRoles()))
                .toList();
    }

    @Transactional
    public Project create(UUID creatorId, String name, String key, String description,
                          String repository, LocalDate deadline) {
        String normalizedKey = key.trim().toUpperCase();
        if (projects.existsByKey(normalizedKey)) {
            throw new DomainException("Проект с ключом " + normalizedKey + " уже есть");
        }
        User creator = users.findById(creatorId).orElseThrow(() -> new NotFoundException("Пользователь не найден"));
        Project project = new Project(name, normalizedKey, description, repository, deadline);
        Membership manager = project.addMember(creator, EnumSet.of(ProjectRole.MANAGER));
        projects.save(project);
        history.save(new ProjectHistoryEntry(project, manager, "Проект создан", null, project.getName(), null));
        return project;
    }

    @Transactional(readOnly = true)
    public Membership requireMembership(UUID userId, UUID projectId) {
        return memberships.findActive(userId, projectId)
                .orElseThrow(() -> new ForbiddenException("У вас нет доступа к этому проекту"));
    }

    @Transactional(readOnly = true)
    public ProjectDetails details(UUID userId, UUID projectId) {
        Membership me = requireMembership(userId, projectId);
        Project project = me.getProject();
        List<MemberView> members = project.getActiveMemberships().stream()
                .map(m -> new MemberView(m.getId(), m.getUser().getName(), m.getUser().getEmail(), m.getRoles()))
                .toList();
        List<HistoryView> changes = history.findByProjectIdOrderByCreatedAtDesc(project.getId()).stream()
                .map(history -> new HistoryView(history.getAuthor().getUser().getName(), history.getAction(), history.getOldValue(),
                        history.getNewValue(), history.getReason(), LocalTimes.of(history.getCreatedAt())))
                .toList();
        return new ProjectDetails(project.getId(), project.getName(), project.getKey(), project.getDescription(),
                project.getRepository(), project.getDeadline(),
                bugs.countOpen(project.getId(), FINAL_STATUSES), me.getRoles(), members,
                me.has(ProjectRole.MANAGER), me.hasAny(ProjectRole.MANAGER, ProjectRole.TEAM_LEAD), changes);
    }

    @Transactional
    public void addMember(UUID userId, UUID projectId, String email, Set<ProjectRole> roles) {
        Membership membership = requireManager(userId, projectId);
        User user = users.findByEmail(User.normalize(email))
                .orElseThrow(() -> new DomainException("Пользователь " + email.trim() + " не зарегистрирован"));
        Membership member = membership.getProject().addMember(user, roles == null ? Set.of() : roles);
        memberships.save(member);
        history.save(new ProjectHistoryEntry(membership.getProject(), membership, "Добавлен участник", null,
                user.getName() + " · " + titles(member.getRoles()), null));
    }

    @Transactional
    public void changeRoles(UUID userId, UUID projectId, UUID membershipId, Set<ProjectRole> roles) {
        Membership membership = requireManager(userId, projectId);
        Membership member = memberOf(membership.getProject(), membershipId);
        if (member.getId().equals(membership.getId()) && (roles == null || !roles.contains(ProjectRole.MANAGER))) {
            throw new DomainException("Нельзя снять роль руководителя с самого себя");
        }
        String before = titles(member.getRoles());
        member.changeRoles(roles);
        history.save(new ProjectHistoryEntry(membership.getProject(), membership, "Изменены роли · " + member.getUser().getName(),
                before, titles(member.getRoles()), null));
    }

    @Transactional
    public void removeMember(UUID userId, UUID projectId, UUID membershipId) {
        Membership me = requireManager(userId, projectId);
        Membership member = memberOf(me.getProject(), membershipId);
        if (member.getId().equals(me.getId())) {
            throw new DomainException("Нельзя исключить из проекта самого себя");
        }
        member.disable();
        history.save(new ProjectHistoryEntry(me.getProject(), me, "Участник исключён", member.getUser().getName(), null, null));
    }

    private Membership memberOf(Project project, UUID membershipId) {
        return memberships.findById(membershipId)
                .filter(membership -> membership.getProject().getId().equals(project.getId()))
                .filter(Membership::isActive)
                .orElseThrow(() -> new NotFoundException("Участник не найден"));
    }

    private static String titles(Set<ProjectRole> roles) {
        return roles.stream().sorted().map(ProjectRole::getTitle).collect(Collectors.joining(", "));
    }

    @Transactional
    public void changeDeadline(UUID userId, UUID projectId, LocalDate deadline, String reason) {
        Membership membership = requireMembership(userId, projectId);
        if (!membership.hasAny(ProjectRole.TEAM_LEAD, ProjectRole.MANAGER)) {
            throw new ForbiddenException("Дедлайн проекта меняют руководитель и тимлид");
        }
        if (deadline != null && deadline.isBefore(LocalDate.now())) {
            throw new DomainException("Дедлайн не может быть в прошлом");
        }
        Project project = membership.getProject();
        String before = project.getDeadline() == null ? null : project.getDeadline().toString();
        if (deadline != null && (project.getDeadline() == null || deadline.isBefore(project.getDeadline()))
                && bugs.existsByProjectIdAndDeadlineAfterAndStatusNotIn(projectId, deadline, FINAL_STATUSES)) {
            throw new DomainException("Сначала перенесите сроки открытых багов, которые выходят за новый дедлайн проекта");
        }
        project.changeDeadline(deadline);
        history.save(new ProjectHistoryEntry(project, membership, "Изменён дедлайн проекта", before,
                deadline == null ? null : deadline.toString(), reason == null || reason.isBlank() ? null : reason.trim()));
    }

    private Membership requireManager(UUID userId, UUID projectId) {
        Membership membership = requireMembership(userId, projectId);
        if (!membership.has(ProjectRole.MANAGER)) {
            throw new ForbiddenException("Составом команды управляет руководитель проекта");
        }
        return membership;
    }

    @Transactional
    public Project lockForNewBug(UUID projectId) {
        return projects.findForUpdate(projectId).orElseThrow(() -> new NotFoundException("Проект не найден"));
    }

    @Transactional(readOnly = true)
    public ProjectRef ref(UUID userId, UUID projectId) {
        Membership me = requireMembership(userId, projectId);
        Project project = me.getProject();
        List<MemberView> members = project.getActiveMemberships().stream()
                .map(m -> new MemberView(m.getId(), m.getUser().getName(), m.getUser().getEmail(), m.getRoles()))
                .toList();
        return new ProjectRef(project.getId(), project.getName(), project.getKey(), me.getId(), members);
    }

    public record ProjectRef(UUID id, String name, String key, UUID myMembershipId, List<MemberView> members) {
    }

    public record ProjectSummary(UUID id, String name, String key, LocalDate deadline,
                                 long openBugs, Set<ProjectRole> myRoles) {
    }

    public record MemberView(UUID membershipId, String name, String email, Set<ProjectRole> roles) {
    }

    public record ProjectDetails(UUID id, String name, String key, String description, String repository,
                                 LocalDate deadline, long openBugs, Set<ProjectRole> myRoles,
                                 List<MemberView> members, boolean canManageTeam, boolean canChangeDeadline,
                                 List<HistoryView> history) {
    }

    public record HistoryView(String author, String action, String oldValue, String newValue, String reason,
                              LocalDateTime createdAt) {
    }
}
