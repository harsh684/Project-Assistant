package com.projectanalyser.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SourceRepositoryStore extends JpaRepository<SourceRepository, Long> {

    List<SourceRepository> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);

    Optional<SourceRepository> findByOwnerIdAndFullName(Long ownerId, String fullName);

    Optional<SourceRepository> findByIdAndOwnerId(Long id, Long ownerId);
}
