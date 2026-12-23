package io.github.nmaksimka.bugtrack.fix;

import io.github.nmaksimka.bugtrack.bug.BugStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface FixAttemptRepository extends JpaRepository<FixAttempt, UUID> {

    List<FixAttempt> findByBugIdOrderByNumberDesc(UUID bugId);

    int countByBugId(UUID bugId);

    @Query("""
            select f from FixAttempt f join fetch f.bug b left join fetch b.assignee a left join fetch a.user
            left join f.reviewer r
            where b.project.id = :projectId and b.status = :status
                    and (r.id = :reviewerId or (r is null and f.developer.id <> :reviewerId))
                    and f.number = (select max(o.number) from FixAttempt o where o.bug = b)
            order by b.number desc
        """)
    List<FixAttempt> findWaitingFor(UUID projectId, UUID reviewerId, BugStatus status);
}
