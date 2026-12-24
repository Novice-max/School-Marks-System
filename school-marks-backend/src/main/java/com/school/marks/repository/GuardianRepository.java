package com.school.marks.repository;

import com.school.marks.model.Guardian;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface GuardianRepository extends JpaRepository<Guardian, Long> {
    Optional<Guardian> findByPhone(String phone);
}
