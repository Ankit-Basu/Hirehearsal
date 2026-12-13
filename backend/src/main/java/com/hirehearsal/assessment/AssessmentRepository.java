package com.hirehearsal.assessment;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssessmentRepository extends JpaRepository<Assessment, String> {

    Page<Assessment> findByOwnerIdAndStatusOrderBySubmittedAtDesc(String ownerId, AssessmentStatus status,
            Pageable pageable);

    long countByOwnerId(String ownerId);

    List<Assessment> findByIdInAndOwnerIsNull(List<String> ids);
}
