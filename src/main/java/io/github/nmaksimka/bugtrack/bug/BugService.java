package io.github.nmaksimka.bugtrack.bug;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.common.LocalTimes;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import io.github.nmaksimka.bugtrack.discussion.Attachment;
import io.github.nmaksimka.bugtrack.discussion.AttachmentRepository;
import io.github.nmaksimka.bugtrack.discussion.AttachmentStorage;
import io.github.nmaksimka.bugtrack.discussion.Comment;
import io.github.nmaksimka.bugtrack.discussion.CommentRepository;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntry;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntryRepository;
import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.Project;
import io.github.nmaksimka.bugtrack.project.ProjectRole;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.user.User;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class BugService {

    public static final int PAGE_SIZE = 20;
    static final Set<BugStatus> FINAL_STATUSES = EnumSet.of(BugStatus.CLOSED, BugStatus.REJECTED, BugStatus.DUPLICATE);
    private static final Duration BOARD_CLOSED_WINDOW = Duration.ofDays(14);

    private final BugRepository bugs;
    private final BugAccess access;
    private final ProjectService projects;
    private final BugLinkRepository links;
    private final TriageRepository triages;
    private final CommentRepository comments;
    private final AttachmentRepository attachments;
    private final HistoryEntryRepository history;
    private final AttachmentStorage storage;
    private final NotificationService notifications;

    public BugService(BugRepository bugs, BugAccess access, ProjectService projects, BugLinkRepository links,
                      TriageRepository triages, CommentRepository comments, AttachmentRepository attachments,
                      HistoryEntryRepository history, AttachmentStorage storage, NotificationService notifications) {
        this.bugs = bugs;
        this.access = access;
        this.projects = projects;
        this.links = links;
        this.triages = triages;
        this.comments = comments;
        this.attachments = attachments;
        this.history = history;
        this.storage = storage;
        this.notifications = notifications;
    }

    @Transactional(readOnly = true)
    public Page<BugRow> list(UUID userId, UUID projectId, BugFilter filter, int page) {
        projects.requireMembership(userId, projectId);
        PageRequest request = PageRequest.of(Math.max(page, 0), PAGE_SIZE, Sort.by(Sort.Direction.DESC, "number"));
        LocalDate today = LocalDate.now();
        return bugs.findAll(filter.toSpecification(projectId), request).map(bug -> BugRow.of(bug, today));
    }

    @Transactional(readOnly = true)
    public Map<BugStatus, List<BugRow>> board(UUID userId, UUID projectId) {
        projects.requireMembership(userId, projectId);
        LocalDate today = LocalDate.now();
        Map<BugStatus, List<BugRow>> columns = new EnumMap<>(BugStatus.class);
        for (BugStatus status : BugStatus.values()) {
            if (status == BugStatus.REJECTED || status == BugStatus.DUPLICATE) {
                continue;
            }
            columns.put(status, new ArrayList<>());
        }
        Instant closedSince = Instant.now().minus(BOARD_CLOSED_WINDOW);
        for (Bug bug : bugs.findForBoard(projectId, FINAL_STATUSES, closedSince)) {
            List<BugRow> column = columns.get(bug.getStatus());
            if (column != null) {
                column.add(BugRow.of(bug, today));
            }
        }
        return columns;
    }

    @Transactional
    public UUID create(UUID userId, UUID projectId, BugDescription description, Priority priority,
                       Severity severity, List<MultipartFile> files) {
        Membership me = projects.requireMembership(userId, projectId);
        List<AttachmentStorage.UploadedFile> accepted = storage.accept(files);
        Project project = projects.lockForNewBug(projectId);
        Bug bug = bugs.save(new Bug(project, me, description, priority, severity));
        saveAttachments(bug, me, accepted, null);
        history.save(new HistoryEntry(bug, me, "Баг создан", null, bug.getStatus().getTitle()));
        List<User> leads = project.getActiveMemberships().stream()
                .filter(m -> m.has(ProjectRole.TEAM_LEAD))
                .map(Membership::getUser)
                .toList();
        notifications.notify(leads, me.getUser(),
                "Новый баг " + bug.getCode() + ": " + bug.getTitle(), link(bug));
        return bug.getId();
    }

    @Transactional
    public void edit(UUID userId, UUID bugId, long version, BugDescription description) {
        edit(userId, bugId, version, description, List.of(), Set.of());
    }

    @Transactional
    public void edit(UUID userId, UUID bugId, long version, BugDescription description,
                     List<MultipartFile> files, Set<UUID> removeFiles) {
        BugAccess.Access a = access.require(userId, bugId);
        Bug bug = a.bug();
        bug.requireVersion(version);
        boolean wasNeedsInfo = bug.getStatus() == BugStatus.NEEDS_INFO;
        bug.edit(a.me(), description);
        List<AttachmentStorage.UploadedFile> added = storage.accept(files);
        Set<UUID> removed = removeFiles == null ? Set.of() : removeFiles;
        List<Attachment> current = attachments.findAllByBug(bugId).stream()
                .filter(f -> f.getComment() == null && f.getVerificationResult() == null).toList();
        List<Attachment> deleting = current.stream().filter(f -> removed.contains(f.getId())).toList();
        if (deleting.size() != removed.size()) {
            throw new DomainException("Можно удалить только вложения описания этого бага");
        }
        if (current.size() - deleting.size() + added.size() > 5) {
            throw new DomainException("В описании может быть не более 5 файлов");
        }
        bugs.saveAndFlush(bug);
        for (Attachment file : deleting) {
            attachments.delete(file);
            storage.deleteAfterCommit(file.getStorageKey());
            history.save(new HistoryEntry(bug, a.me(), "Удалено вложение", file.getFileName(), null));
        }
        attachments.flush();
        saveAttachments(bug, a.me(), added, null);
        for (AttachmentStorage.UploadedFile file : added) {
            history.save(new HistoryEntry(bug, a.me(), "Добавлено вложение", null, file.name()));
        }
        history.save(new HistoryEntry(bug, a.me(), "Описание изменено",
                wasNeedsInfo ? BugStatus.NEEDS_INFO.getTitle() : null,
                wasNeedsInfo ? bug.getStatus().getTitle() : null));
        bugs.saveAndFlush(bug);
    }

    @Transactional
    public void takeToWork(UUID userId, UUID bugId, long version) {
        BugAccess.Access a = access.require(userId, bugId);
        Bug bug = a.bug();
        bug.requireVersion(version);
        if (!a.me().has(ProjectRole.DEVELOPER)) {
            throw new ForbiddenException("Взять баг в работу может только разработчик");
        }
        String before = bug.getStatus().getTitle();
        bug.startWork(a.me());
        history.save(new HistoryEntry(bug, a.me(), "Начата работа", before,
                bug.getStatus().getTitle() + " · " + a.me().getUser().getName()));
        bugs.saveAndFlush(bug);
    }

    @Transactional(readOnly = true)
    public boolean canEditLinks(UUID userId, UUID bugId) {
        return access.require(userId, bugId).me().hasAny(ProjectRole.MANAGER, ProjectRole.TEAM_LEAD);
    }

    @Transactional
    public void updateLink(UUID userId, UUID bugId, UUID linkId, LinkType type, boolean remove) {
        BugAccess.Access a = access.require(userId, bugId);
        if (!a.me().hasAny(ProjectRole.MANAGER, ProjectRole.TEAM_LEAD)) {
            throw new ForbiddenException("Изменять связи могут руководитель и тимлид");
        }
        BugLink link = links.findAllFor(bugId).stream().filter(l -> linkId.equals(l.getId()))
                .findFirst().orElseThrow(() -> new DomainException("Связь не найдена"));
        Bug source = link.getSource();
        Bug target = link.getTarget();
        LinkType old = link.getType();
        if (old == LinkType.DUPLICATE || type == LinkType.DUPLICATE) {
            throw new DomainException("Дубликаты определяются при триаже");
        }
        if (remove) {
            links.delete(link);
        } else {
            if (type == null || type == old) throw new DomainException("Выберите другой тип связи");
            if (type == LinkType.BLOCKS && !source.getStatus().isFinal() && target.getStatus() == BugStatus.CLOSED) {
                throw new DomainException("Нельзя заблокировать уже закрытый баг");
            }
            if (links.existsBySourceIdAndTargetIdAndType(source.getId(), target.getId(), type)) {
                throw new DomainException("Такая связь уже есть");
            }
            link.changeType(type);
        }
        String pair = source.getCode() + " → " + target.getCode() + " · ";
        for (Bug endpoint : List.of(source, target)) {
            history.save(new HistoryEntry(endpoint, a.me(), remove ? "Связь удалена" : "Связь изменена",
                    pair + old.getTitle(), remove ? null : pair + type.getTitle()));
        }
    }

    @Transactional
    public void link(UUID userId, UUID bugId, LinkType type, String targetCode) {
        if (type == LinkType.DUPLICATE) {
            throw new DomainException("Дубликат отмечается через триаж");
        }
        BugAccess.Access a = access.require(userId, bugId);
        Bug bug = a.bug();
        Bug target = access.findInProject(bug.getProject(), targetCode);
        if (type == LinkType.BLOCKS && !bug.getStatus().isFinal() && target.getStatus() == BugStatus.CLOSED) {
            throw new DomainException("Нельзя заблокировать уже закрытый баг");
        }
        if (links.existsBySourceIdAndTargetIdAndType(bug.getId(), target.getId(), type)) {
            throw new DomainException("Такая связь уже есть");
        }
        links.save(new BugLink(bug, target, type));
        history.save(new HistoryEntry(bug, a.me(), "Добавлена связь", null,
                type.getTitle() + " · " + target.getCode()));
    }

    @Transactional(readOnly = true)
    public BugCard card(UUID userId, UUID bugId) {
        BugAccess.Access a = access.require(userId, bugId);
        Bug bug = a.bug();
        Membership me = a.me();
        List<Attachment> allFiles = attachments.findAllByBug(bug.getId());
        Map<UUID, List<BugCard.FileView>> filesByComment = allFiles.stream()
                .filter(f -> f.getComment() != null)
                .collect(Collectors.groupingBy(f -> f.getComment().getId(),
                        Collectors.mapping(BugService::fileView, Collectors.toList())));
        List<BugCard.FileView> bugFiles = allFiles.stream()
                .filter(f -> f.getComment() == null && f.getVerificationResult() == null)
                .map(BugService::fileView)
                .toList();
        List<BugCard.CommentView> commentViews = comments.findAllByBug(bug.getId()).stream()
                .map(c -> new BugCard.CommentView(c.getAuthor().getUser().getName(), c.getText(), c.isObstacle(),
                        LocalTimes.of(c.getCreatedAt()), filesByComment.getOrDefault(c.getId(), List.of())))
                .toList();
        List<BugCard.HistoryView> historyViews = history.findAllByBug(bug.getId()).stream()
                .map(h -> new BugCard.HistoryView(h.getAuthor().getUser().getName(), h.getAction(),
                        h.getOldValue(), h.getNewValue(), LocalTimes.of(h.getCreatedAt())))
                .toList();
        List<BugCard.TriageView> decisions = triages.findAllByBug(bug.getId()).stream()
                .map(t -> new BugCard.TriageView(t.getAuthor().getUser().getName(), t.getDecision(),
                        t.getReason(), LocalTimes.of(t.getDecidedAt())))
                .toList();
        List<BugCard.LinkView> linkViews = links.findAllFor(bug.getId()).stream()
                .map(l -> linkView(bug, l))
                .toList();
        boolean canTriage = bug.getStatus() == BugStatus.NEW && me.hasAny(ProjectRole.TEAM_LEAD, ProjectRole.MANAGER);
        BugCard.Permissions can = new BugCard.Permissions(
                bug.canBeEditedBy(me), canTriage, bug.canBeTakenBy(me), !bug.getStatus().isFinal());
        return new BugCard(bug.getId(), bug.getProject().getId(), bug.getProject().getName(), bug.getCode(),
                bug.getTitle(), bug.getDescription(), bug.getSteps(), bug.getExpected(), bug.getActual(),
                bug.getEnvironment(), bug.getStatus(), bug.getPriority(), bug.getSeverity(), bug.getDeadline(),
                bug.isOverdue(LocalDate.now()), bug.isReturned(), bug.getAuthor().getUser().getName(),
                bug.getAssignee() == null ? null : bug.getAssignee().getUser().getName(),
                LocalTimes.of(bug.getCreatedAt()), LocalTimes.of(bug.getUpdatedAt()), bug.getVersion(),
                bugFiles, commentViews, historyViews, decisions, linkViews, can);
    }

    @Transactional(readOnly = true)
    public BugDescription description(UUID userId, UUID bugId) {
        Bug bug = access.require(userId, bugId).bug();
        return new BugDescription(bug.getTitle(), bug.getDescription(), bug.getSteps(), bug.getExpected(),
                bug.getActual(), bug.getEnvironment());
    }

    @Transactional
    public void comment(UUID userId, UUID bugId, String text, List<MultipartFile> files) {
        BugAccess.Access a = access.require(userId, bugId);
        List<AttachmentStorage.UploadedFile> accepted = storage.accept(files);
        Comment comment = comments.save(Comment.of(a.bug(), a.me(), text));
        saveAttachments(a.bug(), a.me(), accepted, comment);
    }

    @Transactional(readOnly = true)
    public DownloadedFile download(UUID userId, UUID attachmentId) {
        Attachment attachment = attachments.findWithBug(attachmentId)
                .orElseThrow(() -> new NotFoundException("Файл не найден"));
        projects.requireMembership(userId, attachment.getBug().getProject().getId());
        return new DownloadedFile(attachment.getFileName(), attachment.getContentType(), attachment.getSize(),
                storage.load(attachment.getStorageKey()));
    }

    private void saveAttachments(Bug bug, Membership me, List<AttachmentStorage.UploadedFile> files,
                                 Comment comment) {
        for (AttachmentStorage.UploadedFile file : files) {
            String key = storage.store(file, me.getUser().getId(), bug.getId());
            Attachment attachment = new Attachment(bug, file.name(), file.contentType(), file.size(), key, me);
            if (comment != null) {
                attachment.attachTo(comment);
            }
            attachments.save(attachment);
        }
    }

    static String link(Bug bug) {
        return "/bugs/" + bug.getId();
    }

    public static BugCard.FileView fileView(Attachment a) {
        return new BugCard.FileView(a.getId(), a.getFileName(), a.getSize(),
                a.getContentType().startsWith("image/"), a.getUploadedBy().getUser().getName());
    }

    private static BugCard.LinkView linkView(Bug current, BugLink link) {
        boolean outgoing = link.getSource().getId().equals(current.getId());
        Bug other = outgoing ? link.getTarget() : link.getSource();
        String relation = switch (link.getType()) {
            case DUPLICATE -> outgoing ? "Дубликат бага" : "Его дубликат";
            case BLOCKS -> outgoing ? "Блокирует" : "Заблокирован";
            case REGRESSION -> outgoing ? "Регрессия после" : "Вызвал регрессию";
            case RELATED -> "Связан";
        };
        return new BugCard.LinkView(link.getId(), link.getType(), outgoing, other.getId(), other.getCode(), other.getTitle(), other.getStatus(), relation);
    }

    public record DownloadedFile(String name, String contentType, long size, Resource content) {
    }
}
