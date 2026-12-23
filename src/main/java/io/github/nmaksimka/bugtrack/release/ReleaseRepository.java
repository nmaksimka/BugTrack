package io.github.nmaksimka.bugtrack.release;

import io.github.nmaksimka.bugtrack.bug.Bug;
import io.github.nmaksimka.bugtrack.common.DomainException;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReleaseRepository extends JpaRepository<Release, UUID> {

    List<Release> findByProjectIdOrderByPlannedDateAsc(UUID projectId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Bug b where b.id = :bugId")
    Optional<Bug> lockBug(UUID bugId);

    @Query("""
            select count(i) from ReleaseItem i
            where i.bug.id = :bugId and i.excluded = false and i.release.status = :status
            and i.release.id <> :ignoredReleaseId
            """)
    long countOtherAssignments(UUID bugId, UUID ignoredReleaseId, ReleaseStatus status);

    default void requireAvailable(UUID bugId, UUID ignoredReleaseId) {
        lockBug(bugId).orElseThrow(() -> new DomainException("Баг не найден"));
        if (countOtherAssignments(bugId, ignoredReleaseId, ReleaseStatus.PLANNED) > 0) {
            throw new DomainException("Баг уже включён в другой планируемый релиз. Используйте перенос");
        }
    }
}
