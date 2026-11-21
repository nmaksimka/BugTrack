package io.github.nmaksimka.bugtrack.discussion;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface CommentRepository extends JpaRepository<Comment, UUID> {

    @Query("select c from Comment c join fetch c.author a join fetch a.user where c.bug.id = :bugId order by c.createdAt")
    List<Comment> findAllByBug(UUID bugId);
}
