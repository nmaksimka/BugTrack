package io.github.nmaksimka.bugtrack;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.nmaksimka.bugtrack.bug.Bug;
import io.github.nmaksimka.bugtrack.bug.BugDescription;
import io.github.nmaksimka.bugtrack.bug.Priority;
import io.github.nmaksimka.bugtrack.bug.Severity;
import io.github.nmaksimka.bugtrack.bug.Triage;
import io.github.nmaksimka.bugtrack.bug.TriageDecision;
import io.github.nmaksimka.bugtrack.discussion.Comment;
import io.github.nmaksimka.bugtrack.discussion.HistoryEntry;
import io.github.nmaksimka.bugtrack.project.Membership;
import io.github.nmaksimka.bugtrack.project.Project;
import jakarta.persistence.EntityManager;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;

final class BugzillaSample {

    static final String RESOURCE = "demo/bugzilla-firefox.json";
    private static final String SOURCE_URL = "https://bugzilla.mozilla.org/show_bug.cgi?id=";
    private static final Map<String, String> REJECT_REASONS = Map.of(
            "INVALID", "Не ошибка Firefox: проблема на стороне сайта или окружения",
            "WONTFIX", "Поведение оставлено как есть",
            "WORKSFORME", "Не воспроизводится",
            "INACTIVE", "Нет ответа от автора, закрыт по неактивности",
            "INCOMPLETE", "Недостаточно данных для воспроизведения");

    private final EntityManager entityManager;

    BugzillaSample(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    static List<Entry> read(ObjectMapper mapper) {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            return mapper.readValue(in, new TypeReference<>() {
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось прочитать " + RESOURCE, e);
        }
    }

    void importInto(Project project, List<Entry> records, Membership tester, Membership lead, Membership developer) {
        for (Entry r : records) {
            Bug bug = new Bug(project, tester, r.description(), r.toPriority(), r.toSeverity());
            entityManager.persist(bug);
            history(bug, tester, "Баг создан", null, "Новый");
            history(bug, tester, "Импортирован из Bugzilla", null, "#" + r.bugzillaId());
            switch (r.status()) {
                case "NEW" -> {
                    bug.accept(r.toPriority(), r.toSeverity(), null, null);
                    decide(bug, lead, TriageDecision.ACCEPTED, "Подтверждён в Bugzilla");
                    history(bug, lead, "Триаж: принят", "Новый", "Назначен · без исполнителя");
                }
                case "ASSIGNED" -> {
                    bug.accept(r.toPriority(), r.toSeverity(), null, developer);
                    bug.startWork(developer);
                    decide(bug, lead, TriageDecision.ACCEPTED, "Подтверждён в Bugzilla");
                    history(bug, lead, "Триаж: принят", "Новый", "Назначен · " + developer.getUser().getName());
                    history(bug, developer, "Начата работа", "Назначен", "В работе · " + developer.getUser().getName());
                }
                case "RESOLVED", "VERIFIED", "CLOSED" -> resolve(bug, lead, r.resolution());
                default -> {
                }
            }
            List<String> comments = r.comments() == null ? List.of() : r.comments();
            for (int i = 0; i < comments.size(); i++) {
                entityManager.persist(Comment.of(bug, i % 2 == 0 ? lead : developer, comments.get(i)));
            }
        }
    }

    private void resolve(Bug bug, Membership lead, String resolution) {
        if ("DUPLICATE".equals(resolution)) {
            bug.markDuplicate();
            decide(bug, lead, TriageDecision.DUPLICATE, "Дубликат бага в Bugzilla, исходный баг в этот проект не импортирован");
            history(bug, lead, "Триаж: дубликат", "Новый", "Дубликат");
            return;
        }
        String reason = REJECT_REASONS.getOrDefault(resolution, "Закрыт в Bugzilla: " + resolution);
        bug.reject();
        decide(bug, lead, TriageDecision.REJECTED, reason);
        history(bug, lead, "Триаж: отклонён", "Новый", "Отклонён");
    }

    private void decide(Bug bug, Membership lead, TriageDecision decision, String reason) {
        entityManager.persist(new Triage(bug, decision, reason, lead));
    }

    private void history(Bug bug, Membership author, String action, String oldValue, String newValue) {
        entityManager.persist(new HistoryEntry(bug, author, action, oldValue, newValue));
    }

    record Entry(long bugzillaId, String summary, String status, String resolution, String severity,
                  String priority, String component, String environment, String created,
                  String steps, String expected, String actual, List<String> comments) {

        BugDescription description() {
            String about = "Компонент: " + component + "\nИсточник: " + SOURCE_URL + bugzillaId;
            return new BugDescription(summary, about, steps, expected, actual, environment);
        }

        Severity toSeverity() {
            return switch (severity) {
                case "S1" -> Severity.CRITICAL;
                case "S2", "S3" -> Severity.MAJOR;
                default -> Severity.MINOR;
            };
        }

        Priority toPriority() {
            return switch (priority) {
                case "P1" -> Priority.HIGH;
                case "P2" -> Priority.MEDIUM;
                default -> Priority.LOW;
            };
        }
    }
}
