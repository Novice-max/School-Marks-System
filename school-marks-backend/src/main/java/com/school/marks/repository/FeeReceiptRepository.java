package com.school.marks.repository;

import com.school.marks.model.FeeReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface FeeReceiptRepository extends JpaRepository<FeeReceipt, Long> {
    Optional<FeeReceipt> findByReceiptNo(String receiptNo);
}
