package org.noep.sa1.examconfig.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.web.ExamDtos.ExamView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Examination catalogue")
@RestController
@RequestMapping("/api/exams")
@RequiredArgsConstructor
public class ExamCatalogController {

    private final ExamConfigService service;

    @Operation(summary = "Published examinations (applicationOpen tells whether new applications are accepted)")
    @GetMapping
    public List<ExamView> catalogue() {
        return service.publishedCatalogue();
    }

    @GetMapping("/{code}")
    public ExamView exam(@PathVariable String code) {
        return service.publishedExam(code);
    }
}
