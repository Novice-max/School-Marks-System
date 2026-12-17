package com.school.marks.controller;

import com.school.marks.model.AcademicYear;
import com.school.marks.repository.AcademicYearRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Year list for the Reports year selector (newest first; one is current). */
@RestController
@RequestMapping("/api/admin/academic-years")
@RequiredArgsConstructor
public class AcademicYearController {

    private final AcademicYearRepository yearRepository;

    @GetMapping
    public ResponseEntity<List<AcademicYear>> list() {
        return ResponseEntity.ok(yearRepository.findAllByOrderByAcademicYearDesc());
    }
}
