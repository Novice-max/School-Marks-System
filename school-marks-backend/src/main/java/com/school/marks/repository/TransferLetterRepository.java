package com.school.marks.repository;

import com.school.marks.model.TransferLetter;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TransferLetterRepository extends JpaRepository<TransferLetter, Long> {
    List<TransferLetter> findByCodeOrderByIssuedAtDesc(String code);
    List<TransferLetter> findTop50ByOrderByIssuedAtDesc();
}
