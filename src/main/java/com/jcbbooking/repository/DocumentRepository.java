package com.jcbbooking.repository;

import com.jcbbooking.model.Document;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface DocumentRepository extends JpaRepository<Document, Long> {
    List<Document> findAllByEntityTypeAndEntityIdIn(String entityType, List<Long> ids);
    List<Document> findAllByEntityTypeAndEntityId(String entityType, Long entityId);
}
