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
            where f.reviewer.id = :reviewerId and b.status = :status
                    and f.number = (select max(o.number) from FixAttempt o where o.bug = b)
            order by b.number desc
        """)
    List<FixAttempt> findWaitingFor(UUID reviewerId, BugStatus status);
}
