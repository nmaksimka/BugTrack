package io.github.nmaksimka.bugtrack.fix;

import io.github.nmaksimka.bugtrack.bug.*;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.common.LocalTimes;
import io.github.nmaksimka.bugtrack.discussion.*;
import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.MembershipRepository;
import io.github.nmaksimka.bugtrack.project.ProjectRole;
import io.github.nmaksimka.bugtrack.release.Release;
import io.github.nmaksimka.bugtrack.release.ReleaseRepository;
import io.github.nmaksimka.bugtrack.release.ReleaseStatus;
import io.github.nmaksimka.bugtrack.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class FixService {
    private final BugAccess bugAccess;
    private final BugRepository bugRepository;
    private final FixAttemptRepository fixAttemptRepository;
    private final VerificationResultRepository verificationResultRepository;
    private final MembershipRepository membershipRepository;
    private final ReleaseRepository releaseRepository;
    private final HistoryEntryRepository historyEntryRepository;
    private final NotificationService notificationService;
    private final CommentRepository commentRepository;
    private final AttachmentRepository attachmentRepository;
    private final AttachmentStorage attachmentStorage;
    private final BugLinkRepository bugLinks;

    public FixService(BugAccess access, BugRepository bugRepository, FixAttemptRepository attemptRepository,
                      VerificationResultRepository verificationResultRepository, MembershipRepository membershipRepository,
                      ReleaseRepository releaseRepository, HistoryEntryRepository historyEntryRepository,
                      NotificationService notificationService, CommentRepository commentRepository, AttachmentRepository attachmentRepository, AttachmentStorage attachmentStorage,
                      BugLinkRepository bugLinks) {
        this.bugAccess = access;
        this.bugRepository = bugRepository;
        this.fixAttemptRepository = attemptRepository;
        this.verificationResultRepository = verificationResultRepository;
        this.membershipRepository = membershipRepository;
        this.releaseRepository = releaseRepository;
        this.historyEntryRepository = historyEntryRepository;
        this.notificationService = notificationService;
        this.commentRepository = commentRepository;
        this.attachmentRepository = attachmentRepository;
        this.attachmentStorage = attachmentStorage;
        this.bugLinks = bugLinks;
    }

    @Transactional(readOnly = true)
    public FixPanel panel(UUID userId, UUID bugId) {
        BugAccess.Access access = bugAccess.require(userId, bugId);
        Bug bug = access.bug();
        Membership me = access.me();
        List<FixAttempt> all = fixAttemptRepository.findByBugIdOrderByNumberDesc(bug.getId());
        List<AttemptView> views = all.stream().map(this::view).toList();
        boolean canSubmit = bug.getStatus() == BugStatus.IN_PROGRESS
                && bug.getAssignee() != null && bug.getAssignee().getId().equals(me.getId());
        boolean canVerify = bug.getStatus() == BugStatus.IN_REVIEW
                && !all.isEmpty() && all.get(0).getReviewer() != null
                && all.get(0).getReviewer().getId().equals(me.getId()) && me.has(ProjectRole.TESTER);
        boolean canClaim = bug.getStatus() == BugStatus.IN_REVIEW && !all.isEmpty()
                && all.get(0).getReviewer() == null && me.has(ProjectRole.TESTER)
                && !all.get(0).getDeveloper().getId().equals(me.getId());
        List<Option> reviewers = bug.getProject().getActiveMemberships().stream()
                .filter(membership -> membership.has(ProjectRole.TESTER))
                .filter(membership -> !membership.getId().equals(me.getId()))
                .map(membership -> new Option(membership.getId(), membership.getUser().getName())).toList();
        List<Option> plannedReleases = releaseRepository.findByProjectIdOrderByPlannedDateAsc(bug.getProject().getId()).stream()
                .filter(release -> release.getStatus() == ReleaseStatus.PLANNED)
                .map(release -> new Option(release.getId(), release.getVersion()))
                .toList();
        return new FixPanel(views, canSubmit, canVerify, canClaim, reviewers, plannedReleases);
    }

    @Transactional
    public void submit(UUID userId, UUID bugId, SubmitCommand submitCommand) {
        BugAccess.Access access = bugAccess.require(userId, bugId);
        Bug bug = access.bug();
        Membership me = access.me();
        if(!me.has(ProjectRole.DEVELOPER)) {
            throw new ForbiddenException("Передать исправление может только разработчик");
        }
        bug.requireVersion(submitCommand.version());
        for(String link : submitCommand.details().changeLinks()) {
            if(!link.startsWith("https://") && !link.startsWith("http://")) {
                throw new DomainException("Ссылка должна начинаться с http:// или https://");
            }
        }
        Membership reviewer = submitCommand.reviewerId() == null ? null : Optional.ofNullable(submitCommand.reviewerId())
                .flatMap(membershipRepository::findById)
                .filter(Membership::isActive)
                .filter(membership -> membership.getProject().getId().equals(bug.getProject().getId()))
                .filter(membership -> membership.has(ProjectRole.TESTER))
                .orElseThrow(() -> new DomainException("Выберите проверяющего из участников проекта"));
        int number = fixAttemptRepository.countByBugId(bug.getId()) + 1;
        FixAttempt attempt = new FixAttempt(bug, number, submitCommand.details(), me, reviewer);
        String before = bug.getStatus().getTitle();
        bug.submitForReview(me);
        fixAttemptRepository.save(attempt);
        historyEntryRepository.save(new HistoryEntry(bug, me, "Исправление № " + number + " передано на проверку", before,
                bug.getStatus().getTitle() + " · " + (reviewer == null ? "без проверяющего" : reviewer.getUser().getName())));
        notificationService.notify(reviewer == null ? bug.getProject().getActiveMemberships().stream()
                        .filter(m -> m.has(ProjectRole.TESTER) && !m.getId().equals(me.getId()))
                        .map(Membership::getUser).toList() : List.of(reviewer.getUser()), me.getUser(),
                "Проверьте исправление бага " + bug.getCode() + ": " +  bug.getTitle(), link(bug));
        bugRepository.saveAndFlush(bug);
    }

    @Transactional
    public void claimReview(UUID userId, UUID bugId, long version) {
        BugAccess.Access access = bugAccess.require(userId, bugId);
        Bug bug = access.bug();
        bug.requireVersion(version);
        if (bug.getStatus() != BugStatus.IN_REVIEW) {
            throw new DomainException("Баг сейчас не на проверке");
        }
        FixAttempt attempt = fixAttemptRepository.findByBugIdOrderByNumberDesc(bugId).stream()
                .findFirst().orElseThrow(() -> new DomainException("У бага нет исправлений"));
        attempt.claimReviewer(access.me());
        fixAttemptRepository.saveAndFlush(attempt);
        historyEntryRepository.save(new HistoryEntry(bug, access.me(), "Проверка взята в работу", null,
                access.me().getUser().getName()));
    }

    @Transactional
    public void verify(UUID userId, UUID bugId, VerifyCommand command, List<MultipartFile> files) {
        List<AttachmentStorage.UploadedFile> evidence = attachmentStorage.accept(files);
        BugAccess.Access access = bugAccess.require(userId, bugId);
        Bug bug = access.bug();
        Membership me = access.me();
        bug.requireVersion(command.version());
        if(bug.getStatus() != BugStatus.IN_REVIEW) {
            throw new DomainException("Баг сейчас не на проверке");
        }
        if (command.verdict() == Verdict.CONFIRMED) {
            List<Bug> blockers = bugLinks.findOpenBlockers(bugId, LinkType.BLOCKS,
                    List.of(BugStatus.CLOSED, BugStatus.REJECTED, BugStatus.DUPLICATE));
            if (!blockers.isEmpty()) {
                throw new DomainException("Сначала завершите блокирующие баги: " +
                        String.join(", ", blockers.stream().map(Bug::getCode).toList()));
            }
        }
        FixAttempt attempt = fixAttemptRepository.findByBugIdOrderByNumberDesc(bug.getId()).stream()
                .findFirst()
                .orElseThrow(() -> new DomainException("У бага нет исправлений"));
        if (!me.has(ProjectRole.TESTER) || attempt.getReviewer() == null
                || !attempt.getReviewer().getId().equals(me.getId())) {
            throw new ForbiddenException("Сначала возьмите проверку в работу");
        }
        String before = bug.getStatus().getTitle();
        Release fixRelease = command.verdict() == Verdict.CONFIRMED ? plannedRelease(bug, command.releaseId()) : null;
        VerificationResult result = switch (command.verdict()) {
            case CONFIRMED -> VerificationResult.confirm(attempt, command.actualResult(), fixRelease, me);
            case RETURNED -> VerificationResult.returnToDeveloper(attempt, command.actualResult(), command.reason(), me);
        };
        verificationResultRepository.save(result);
        for(AttachmentStorage.UploadedFile file : evidence) {
            Attachment attachment = new Attachment(bug, file.name(), file.contentType(), file.size(), attachmentStorage.store(file, me.getUser().getId(), bug.getId()), me);
            attachment.attachTo(result);
            attachmentRepository.save(attachment);
        }
        if(fixRelease != null && !fixRelease.contains(bug)) {
            releaseRepository.requireAvailable(bug.getId(), fixRelease.getId());
            fixRelease.addBug(bug, false);
            historyEntryRepository.save(new HistoryEntry(bug, me, "Добавлен в релиз", null, fixRelease.getVersion()));
        }
        historyEntryRepository.save(new HistoryEntry(bug, me, "Проверка: " + command.verdict().getTitle().toLowerCase(), before, bug.getStatus().getTitle()));
        String text = command.verdict() == Verdict.CONFIRMED ? "Исправление бага " + bug.getCode() + " подтверждено, баг закрыт" :
                "Баг " + bug.getCode() + " возвращён на доработку: " + command.reason().trim();
        notificationService.notify(List.of(attempt.getDeveloper().getUser()), me.getUser(), text, link(bug));
        bugRepository.saveAndFlush(bug);
    }

    @Transactional
    public void recordObstacle(UUID userId, UUID bugId, String text) {
        BugAccess.Access access = bugAccess.require(userId, bugId);
        Bug bug = access.bug();
        Membership me = access.me();
        FixAttempt attempt = fixAttemptRepository.findByBugIdOrderByNumberDesc(bug.getId()).stream()
                .findFirst()
                .orElseThrow(() -> new DomainException("У бага нет исправлений"));
        if(bug.getStatus() != BugStatus.IN_REVIEW || attempt.getReviewer() == null
                || !attempt.getReviewer().getId().equals(me.getId()) || !me.has(ProjectRole.TESTER)) {
            throw new ForbiddenException("Препятствие записывает назначенный проверяющий, пока баг на проверке");
        }
        commentRepository.save(Comment.obstacle(bug, me, text));
        historyEntryRepository.save(new HistoryEntry(bug, me, "Записано препятствие проверки", null, text.trim()));
        notificationService.notify(List.of(attempt.getDeveloper().getUser()), me.getUser(),
                "Проверка бага " + bug.getCode() + " остановлена: " + text.trim(), link(bug));
    }

    private Release plannedRelease(Bug bug, UUID releaseId) {
        if(releaseId == null) return null;
        return releaseRepository.findById(releaseId)
                .filter(release -> release.getProject().getId().equals(bug.getProject().getId()))
                .filter(release -> release.getStatus() == ReleaseStatus.PLANNED)
                .orElseThrow(() -> new DomainException("Выберите планируемый релиз этого проекта"));
    }

    private AttemptView view(FixAttempt fixAttempt) {
        Optional<VerificationResult> verificationResult = verificationResultRepository.findByFixAttemptId(fixAttempt.getId());
        return new AttemptView(
                fixAttempt.getNumber(),
                fixAttempt.getDeveloper().getUser().getName(),
                fixAttempt.getReviewer() == null ? "не назначен" : fixAttempt.getReviewer().getUser().getName(),
                fixAttempt.getDescription(),
                fixAttempt.getChangeLinks(),
                fixAttempt.getNoLinkReason(),
                fixAttempt.getBuild(),
                fixAttempt.getEnvironment(),
                fixAttempt.getInstruction(),
                LocalTimes.of(fixAttempt.getSubmittedAt()),
                verificationResult.map(VerificationResult::getVerdict).orElse(null),
                verificationResult.map(VerificationResult::getActualResult).orElse(null),
                verificationResult.map(VerificationResult::getReturnReason).orElse(null),
                verificationResult.map(VerificationResult::getFixRelease)
                        .map(Release::getVersion).orElse(null),
                verificationResult.map(releaseRepository -> LocalTimes.of(releaseRepository.getVerifiedAt())).orElse(null),
                verificationResult.map(result -> attachmentRepository.findAllByVerificationResult(result.getId()).stream()
                        .map(BugService::fileView).toList()).orElse(List.of()));
    }

    private static String link(Bug bug) {
        return "/bugs/" + bug.getId();
    }

    public record SubmitCommand(long version, UUID reviewerId, FixDetails details) {}
    public record VerifyCommand(long version, Verdict verdict, String actualResult, UUID releaseId, String reason) {}
    public record FixPanel(List<AttemptView> attempts, boolean canSubmit, boolean canVerify, boolean canClaim, List<Option> reviewers, List<Option> releases) {}
    public record AttemptView(int number, String developer, String reviewer, String description, List<String> links,
                              String noLinkReason, String build, String environment, String instruction,
                              LocalDateTime submittedAt, Verdict verdict, String actualResult, String returnReason, String release, LocalDateTime verifiedAt,
                              List<BugCard.FileView> files) {}
    public record Option(UUID id, String name) {}
}
