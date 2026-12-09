package io.github.nmaksimka.bugtrack.bug;

import io.github.nmaksimka.bugtrack.IntegrationTest;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.notification.NotificationService;
import io.github.nmaksimka.bugtrack.project.Project;
import io.github.nmaksimka.bugtrack.project.ProjectRepository;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BugFlowTest extends IntegrationTest {

    @Autowired
    BugService bugService;

    @Autowired
    TriageService triageService;

    @Autowired
    NotificationService notifications;

    @Autowired
    ProjectService projectService;

    @Autowired
    ProjectRepository projects;

    @Autowired
    BugRepository bugs;

    CurrentUser anna;
    CurrentUser sergey;
    CurrentUser ivan;
    CurrentUser admin;
    Project portal;

    @BeforeEach
    void setUp() {
        anna = demoUser("anna");
        sergey = demoUser("sergey");
        ivan = demoUser("ivan");
        admin = demoUser("admin");
        portal = projects.findByKey("BT").orElseThrow();
    }

    @Test
    void createdBugKeepsFilesHistoryAndNotifiesTeamLead() {
        UUID bugId = create(anna, List.of(file("screen.png", "image/png", 2048)));

        BugCard card = bugService.card(anna.id(), bugId);

        assertThat(card.status()).isEqualTo(BugStatus.NEW);
        assertThat(card.files()).singleElement().satisfies(f -> {
            assertThat(f.name()).isEqualTo("screen.png");
            assertThat(f.image()).isTrue();
        });
        assertThat(card.history()).extracting(BugCard.HistoryView::action).containsExactly("Баг создан");
        assertThat(notifications.latest(sergey.id()))
                .anySatisfy(n -> assertThat(n.text()).contains(card.code()).contains("Новый баг"));
        assertThat(notifications.latest(anna.id()))
                .noneSatisfy(n -> assertThat(n.text()).contains(card.code()));
    }

    @Test
    void forbiddenFileTypeRejectsWholeBug() {
        long before = bugs.count();

        assertThatThrownBy(() -> create(anna, List.of(file("virus.exe", "application/octet-stream", 10))))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("разрешены");
        assertThat(bugs.count()).isEqualTo(before);
    }

    @Test
    void acceptedBugIsAssignedAndDeveloperNotified() {
        UUID bugId = create(anna, List.of());
        BugCard card = bugService.card(sergey.id(), bugId);
        UUID ivanMembership = developerId(bugId, "Иван Петров");

        triageService.decide(sergey.id(), bugId, new TriageService.TriageCommand(card.version(),
                TriageDecision.ACCEPTED, Priority.HIGH, Severity.CRITICAL, LocalDate.now().plusDays(2),
                ivanMembership, null, null,"Ломает вход"));

        BugCard after = bugService.card(sergey.id(), bugId);
        assertThat(after.status()).isEqualTo(BugStatus.ASSIGNED);
        assertThat(after.assignee()).isEqualTo("Иван Петров");
        assertThat(after.priority()).isEqualTo(Priority.HIGH);
        assertThat(after.decisions()).singleElement()
                .satisfies(d -> assertThat(d.reason()).isEqualTo("Ломает вход"));
        assertThat(after.history()).last()
                .satisfies(h -> assertThat(h.newValue()).isEqualTo("Назначен · Иван Петров"));
        assertThat(notifications.latest(ivan.id()))
                .anySatisfy(n -> assertThat(n.text()).startsWith("Вам назначен баг " + after.code()));
    }

    @Test
    void testerCannotTriage() {
        UUID bugId = create(anna, List.of());
        long version = bugService.card(anna.id(), bugId).version();

        assertThatThrownBy(() -> triageService.decide(anna.id(), bugId, reject(version, "не баг")))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void staleVersionIsRejected() {
        UUID bugId = create(anna, List.of());
        long version = bugService.card(sergey.id(), bugId).version();
        triageService.decide(sergey.id(), bugId, new TriageService.TriageCommand(version,
                TriageDecision.NEEDS_INFO, null, null, null, null,null, null, "Какой браузер?"));

        assertThatThrownBy(() -> triageService.decide(sergey.id(), bugId, reject(version, "поздно")))
                .isInstanceOf(StaleBugException.class);
    }

    @Test
    void rejectionNeedsReason() {
        UUID bugId = create(anna, List.of());
        long version = bugService.card(sergey.id(), bugId).version();

        assertThatThrownBy(() -> triageService.decide(sergey.id(), bugId, reject(version, "  ")))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("причину");
    }

    @Test
    void duplicateIsLinkedToOriginalOnBothCards() {
        UUID original = create(anna, List.of());
        UUID copy = create(anna, List.of());
        String originalCode = bugService.card(anna.id(), original).code();
        long version = bugService.card(sergey.id(), copy).version();

        triageService.decide(sergey.id(), copy, new TriageService.TriageCommand(version,
                TriageDecision.DUPLICATE, null, null, null, null, null, originalCode, null));

        assertThat(bugService.card(anna.id(), copy).status()).isEqualTo(BugStatus.DUPLICATE);
        assertThat(bugService.card(anna.id(), copy).links()).singleElement()
                .satisfies(l -> assertThat(l.relation()).isEqualTo("Дубликат бага"));
        assertThat(bugService.card(anna.id(), original).links()).singleElement()
                .satisfies(l -> assertThat(l.relation()).isEqualTo("Его дубликат"));
    }

    @Test
    void clarificationGoesBackToTriageAfterAuthorEdits() {
        UUID bugId = create(anna, List.of());
        long version = bugService.card(sergey.id(), bugId).version();
        triageService.decide(sergey.id(), bugId, new TriageService.TriageCommand(version,
                TriageDecision.NEEDS_INFO, null, null, null, null, null, null, "Приложите лог"));
        long afterTriage = bugService.card(anna.id(), bugId).version();

        assertThatThrownBy(() -> bugService.edit(ivan.id(), bugId, afterTriage, description("чужая правка")))
                .isInstanceOf(DomainException.class);

        bugService.edit(anna.id(), bugId, afterTriage, description("Поиск с логом"));

        BugCard card = bugService.card(anna.id(), bugId);
        assertThat(card.status()).isEqualTo(BugStatus.NEW);
        assertThat(card.title()).isEqualTo("Поиск с логом");
        assertThat(notifications.latest(anna.id()))
                .anySatisfy(n -> assertThat(n.text()).contains("Приложите лог"));
    }

    @Test
    void developerTakesUnassignedBug() {
        UUID bugId = create(anna, List.of());
        long version = bugService.card(sergey.id(), bugId).version();
        triageService.decide(sergey.id(), bugId, new TriageService.TriageCommand(version,
                TriageDecision.ACCEPTED, Priority.LOW, Severity.MINOR, null, null, null,null, null));
        BugCard accepted = bugService.card(ivan.id(), bugId);
        assertThat(accepted.can().takeToWork()).isTrue();
        assertThat(bugService.card(anna.id(), bugId).can().takeToWork()).isFalse();

        bugService.takeToWork(ivan.id(), bugId, accepted.version());

        BugCard card = bugService.card(ivan.id(), bugId);
        assertThat(card.status()).isEqualTo(BugStatus.IN_PROGRESS);
        assertThat(card.assignee()).isEqualTo("Иван Петров");
    }

    @Test
    void commentsKeepTheirOwnFiles() {
        UUID bugId = create(anna, List.of());

        bugService.comment(ivan.id(), bugId, "Не воспроизводится", List.of(file("trace.log", "text/plain", 300)));

        BugCard card = bugService.card(anna.id(), bugId);
        assertThat(card.files()).isEmpty();
        assertThat(card.comments()).singleElement().satisfies(c -> {
            assertThat(c.author()).isEqualTo("Иван Петров");
            assertThat(c.files()).extracting(BugCard.FileView::name).containsExactly("trace.log");
        });
    }

    @Test
    void listSearchesByCodeAndTitle() {
        BugFilter byCode = new BugFilter("BT-3", Set.of(), null, null);
        BugFilter byTitle = new BugFilter("ПОИСК", Set.of(), null, null);
        BugFilter needsInfo = new BugFilter("", EnumSet.of(BugStatus.NEEDS_INFO), null, null);

        assertThat(bugService.list(anna.id(), portal.getId(), byCode, 0).getContent())
                .extracting(BugRow::title).contains("Ошибка входа");
        assertThat(bugService.list(anna.id(), portal.getId(), byTitle, 0).getContent())
                .extracting(BugRow::title).contains("Не работает поиск");
        assertThat(bugService.list(anna.id(), portal.getId(), needsInfo, 0).getContent())
                .extracting(BugRow::status).containsOnly(BugStatus.NEEDS_INFO);
    }

    @Test
    void outsiderCannotOpenBug() {
        UUID bugId = create(anna, List.of());

        assertThatThrownBy(() -> bugService.card(admin.id(), bugId)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void manualLinkCannotDuplicateOrPointToItself() {
        UUID first = create(anna, List.of());
        UUID second = create(anna, List.of());
        String secondCode = bugService.card(anna.id(), second).code();
        String firstCode = bugService.card(anna.id(), first).code();

        bugService.link(ivan.id(), first, LinkType.BLOCKS, secondCode);

        assertThat(bugService.card(anna.id(), second).links()).singleElement()
                .satisfies(l -> assertThat(l.relation()).isEqualTo("Заблокирован"));
        assertThatThrownBy(() -> bugService.link(ivan.id(), first, LinkType.BLOCKS, secondCode))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> bugService.link(ivan.id(), first, LinkType.RELATED, firstCode))
                .isInstanceOf(DomainException.class);
    }

    private UUID create(CurrentUser author, List<MultipartFile> files) {
        return bugService.create(author.id(), portal.getId(), description("Падает поиск"), Priority.MEDIUM,
                Severity.MAJOR, files);
    }

    private UUID developerId(UUID bugId, String name) {
        return triageService.developers(sergey.id(), bugId).stream()
                .filter(d -> d.name().equals(name))
                .findFirst()
                .orElseThrow()
                .membershipId();
    }

    private static TriageService.TriageCommand reject(long version, String reason) {
        return new TriageService.TriageCommand(version, TriageDecision.REJECTED, null, null, null, null , null, null, reason);
    }

    private static BugDescription description(String title) {
        return new BugDescription(title, null, "Открыть поиск", "Результаты", "Ошибка 500", "Chrome 131");
    }

    private static MockMultipartFile file(String name, String type, int size) {
        return new MockMultipartFile("files", name, type, new byte[size]);
    }
}
