package io.github.nmaksimka.bugtrack.bug;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BugRepository extends JpaRepository<Bug, UUID>, JpaSpecificationExecutor<Bug> {

    boolean existsByProjectIdAndDeadlineAfterAndStatusNotIn(UUID projectId, java.time.LocalDate deadline,
                                                            Collection<BugStatus> finalStatuses);

    @Query("select count(b) from Bug b where b.project.id = :projectId and b.status not in :finalStatuses")
    long countOpen(UUID projectId, Collection<BugStatus> finalStatuses);

    @Override
    @EntityGraph(attributePaths = {"assignee.user"})
    Page<Bug> findAll(Specification<Bug> specification, Pageable pageable);

    @Query("""
            select b from Bug b join fetch b.assignee a join fetch a.user
            where b.project.id = :projectId and a.id = :membershipId and b.status not in :finalStatuses
            order by b.deadline nulls last, b.number desc
            """)
    List<Bug> findAssigned(UUID projectId, UUID membershipId, Collection<BugStatus> finalStatuses);

    @EntityGraph(attributePaths = {"assignee.user"})
    List<Bug> findByProjectIdOrderByNumberAsc(UUID projectId);

    @Query("select b from Bug b join fetch b.project where b.id = :id")
    Optional<Bug> findWithProject(UUID id);

    Optional<Bug> findByProjectIdAndNumber(UUID projectId, int number);

    @Query("""
            select b from Bug b left join fetch b.assignee a left join fetch a.user
            where b.project.id = :projectId
              and (b.status not in :finalStatuses or b.updatedAt >= :closedSince)
            order by b.number desc
            """)
    List<Bug> findForBoard(UUID projectId, Collection<BugStatus> finalStatuses, Instant closedSince);
}
