package com.hirehearsal.assessment;

import com.hirehearsal.user.AppUser;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One attempt at a mock test: the paper served, what was chosen, and the marks once it is submitted. */
@Entity
@Table(name = "assessments", indexes = {
        @Index(name = "idx_assessments_created_at", columnList = "created_at"),
        @Index(name = "idx_assessments_owner", columnList = "owner_id")})
@Getter
@Setter
@NoArgsConstructor
public class Assessment {

    @Id
    @Column(length = 36)
    private String id;

    /** Null for tests taken as a guest. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "owner_id")
    private AppUser owner;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AssessmentStatus status;

    /** Comma-separated section ids, in the order they appear on the paper. */
    @Column(nullable = false, length = 200)
    private String sections;

    @Column(name = "duration_seconds", nullable = false)
    private int durationSeconds;

    @Column(name = "negative_marking", nullable = false)
    private boolean negativeMarking;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "time_taken_seconds", nullable = false)
    private int timeTakenSeconds;

    @Column(name = "correct_count", nullable = false)
    private int correctCount;

    @Column(name = "wrong_count", nullable = false)
    private int wrongCount;

    @Column(name = "skipped_count", nullable = false)
    private int skippedCount;

    /** Marks after any negative marking; null until the test is submitted. */
    private Double score;

    @OneToMany(mappedBy = "assessment", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("position asc")
    private List<AssessmentQuestion> questions = new ArrayList<>();

    @Version
    private int version;

    public List<String> sectionIds() {
        return Arrays.stream(sections.split(",")).map(String::trim).filter(id -> !id.isEmpty()).toList();
    }

    public Instant deadline() {
        return createdAt.plusSeconds(durationSeconds);
    }

    public boolean expired(Instant now) {
        return now.isAfter(deadline());
    }

    public void add(AssessmentQuestion question) {
        question.setAssessment(this);
        questions.add(question);
    }
}
