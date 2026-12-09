package io.github.nmaksimka.bugtrack.discussion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

    @Query("""
            select a from Attachment a join fetch a.uploadedBy m join fetch m.user
            where a.bug.id = :bugId order by a.uploadedAt
            """)
    List<Attachment> findAllByBug(UUID bugId);

    @Query("""
        select a from Attachment a join fetch a.uploadedBy m join fetch m.user
        where a.verificationResult.id = :resultId order by a.uploadedAt
        """)
    List<Attachment> findAllByVerificationResult(UUID resultId);

    @Query("select a from Attachment a join fetch a.bug b join fetch b.project where a.id = :id")
    Optional<Attachment> findWithBug(UUID id);
}
