package io.github.nmaksimka.bugtrack.bug;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface BugLinkRepository extends JpaRepository<BugLink, UUID> {

    @Query("""
            select l from BugLink l join fetch l.source join fetch l.target
            where l.source.id = :bugId or l.target.id = :bugId
            """)
    List<BugLink> findAllFor(UUID bugId);

    boolean existsBySourceIdAndTargetIdAndType(UUID sourceId, UUID targetId, LinkType type);
}
