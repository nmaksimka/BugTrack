package io.github.nmaksimka.bugtrack.bug;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record BugFilter(String query, Set<BugStatus> statuses, Priority priority, UUID assigneeId) {

    private static final Pattern BUG_CODE = Pattern.compile("^(?:[A-Za-z]{2,10}-)?(\\d{1,9})$");

    public BugFilter {
        query = query == null ? "" : query.trim();
        statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
    }

    public Specification<Bug> toSpecification(UUID projectId) {
        return (root, criteria, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("project").get("id"), projectId));
            if (!statuses.isEmpty()) {
                predicates.add(root.get("status").in(statuses));
            }
            if (priority != null) {
                predicates.add(cb.equal(root.get("priority"), priority));
            }
            if (assigneeId != null) {
                predicates.add(cb.equal(root.get("assignee").get("id"), assigneeId));
            }
            if (!query.isEmpty()) {
                String pattern = "%" + escapeLike(query.toLowerCase()) + "%";
                Predicate byTitle = cb.like(cb.lower(root.get("title")), pattern, '\\');
                Matcher code = BUG_CODE.matcher(query);
                predicates.add(code.matches()
                        ? cb.or(byTitle, cb.equal(root.get("number"), Integer.parseInt(code.group(1))))
                        : byTitle);
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
