package com.hirehearsal.assessment;

import com.hirehearsal.assessment.AssessmentDtos.AssessmentView;
import com.hirehearsal.assessment.AssessmentDtos.SectionInfo;
import com.hirehearsal.assessment.AssessmentDtos.StartAssessmentRequest;
import com.hirehearsal.assessment.AssessmentDtos.SubmitAssessmentRequest;
import com.hirehearsal.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/assessments")
@Tag(name = "Mock tests", description = "Timed multiple-choice placement tests: aptitude, reasoning, verbal, technical")
public class AssessmentController {

    private final AssessmentService service;

    public AssessmentController(AssessmentService service) {
        this.service = service;
    }

    @GetMapping("/sections")
    @Operation(summary = "Sections of the test bank", description = "Ids, labels and how many questions each holds.")
    public List<SectionInfo> sections() {
        return service.sections();
    }

    @PostMapping
    @Operation(summary = "Start a mock test",
            description = "Returns the paper without its answer key. Guests can take tests; signed-in users keep them.")
    public ResponseEntity<AssessmentView> start(@Valid @RequestBody StartAssessmentRequest request) {
        AssessmentView view = service.start(request, CurrentUser.id());
        return ResponseEntity.created(URI.create("/api/assessments/" + view.id())).body(view);
    }

    @PostMapping("/{id}/submit")
    @Operation(summary = "Submit the answer sheet", description = "Marks the test and returns the answer key.")
    public AssessmentView submit(@PathVariable String id, @Valid @RequestBody SubmitAssessmentRequest request) {
        return service.submit(id, request, CurrentUser.id());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a test",
            description = "The paper while it runs, or the result once submitted. Anyone with the link can view it.")
    public AssessmentView get(@PathVariable String id) {
        return service.get(id);
    }
}
