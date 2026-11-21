package io.github.nmaksimka.bugtrack.discussion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface HistoryEntryRepository extends JpaRepository<HistoryEntry, UUID> {

    @Query("select h from HistoryEntry h join fetch h.author a join fetch a.user where h.bug.id = :bugId order by h.createdAt")
    List<HistoryEntry> findAllByBug(UUID bugId);
}
