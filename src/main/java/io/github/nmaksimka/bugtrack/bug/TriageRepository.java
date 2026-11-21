package io.github.nmaksimka.bugtrack.bug;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface TriageRepository extends JpaRepository<Triage, UUID> {

    @Query("select t from Triage t join fetch t.author a join fetch a.user where t.bug.id = :bugId order by t.decidedAt")
    List<Triage> findAllByBug(UUID bugId);
}
