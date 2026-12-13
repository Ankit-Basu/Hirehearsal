package com.hirehearsal.assessment;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Requests and responses for mock tests. */
public final class AssessmentDtos {

    private AssessmentDtos() {
    }

    @Schema(description = "Configure and start a timed multiple-choice mock test")
    public record StartAssessmentRequest(
            @Schema(description = "Section ids; empty or absent means every section")
            @Size(max = 8) List<@NotBlank @Size(max = 40) String> sections,
            @Schema(description = "5 to 40") @NotNull @Min(5) @Max(40) Integer questionCount,
            @Schema(description = "5 to 90; defaults to one minute per question") @Min(5) @Max(90) Integer durationMinutes,
            @Schema(description = "Wrong answers cost a quarter mark") Boolean negativeMarking) {
    }

    public record SubmitAssessmentRequest(
            @NotNull @Size(max = 40) List<@Valid @NotNull AnswerEntry> answers) {
    }

    public record AnswerEntry(
            @NotNull @Min(1) @Max(40) Integer position,
            @Schema(description = "Null when the question was left blank") @Min(0) @Max(9) Integer chosenIndex,
            Boolean flagged,
            @Min(0) @Max(7200) Integer timeSpentSeconds) {
    }

    public record SectionInfo(String id, String label, String blurb, int questionCount) {
    }

    public record SectionRef(String id, String label) {
    }

    public record PaperQuestion(int position, String section, String topic, String difficulty, String prompt,
                                List<String> options) {
    }

    public record SectionScore(String id, String label, int total, int correct, int wrong, int skipped,
                               double score, int accuracy) {
    }

    public record ReviewItem(int position, Integer chosenIndex, int answerIndex, boolean correct, boolean flagged,
                             int timeSpentSeconds, String explanation) {
    }

    public record AssessmentResult(
            Instant submittedAt,
            int timeTakenSeconds,
            boolean timedOut,
            int correct,
            int wrong,
            int skipped,
            double score,
            int maxScore,
            int percent,
            @Schema(description = "Correct answers as a share of attempted ones") int accuracy,
            String band,
            List<SectionScore> sections,
            List<String> weakTopics,
            List<ReviewItem> review) {
    }

    @Schema(description = "A mock test: the paper while it runs, plus the result and answer key once submitted")
    public record AssessmentView(
            String id,
            @Schema(allowableValues = {"in_progress", "submitted"}) String status,
            List<SectionRef> sections,
            int questionCount,
            int durationSeconds,
            boolean negativeMarking,
            Instant createdAt,
            Instant deadline,
            int remainingSeconds,
            List<PaperQuestion> questions,
            AssessmentResult result) {
    }

    public record AssessmentSummary(String id, Instant submittedAt, List<SectionRef> sections, int questionCount,
                                    double score, int maxScore, int percent, String band) {
    }
}
