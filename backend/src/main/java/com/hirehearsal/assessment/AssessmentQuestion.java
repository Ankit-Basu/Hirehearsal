package com.hirehearsal.assessment;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One question as it was served. The prompt and options are copied from the bank so a review still reads
 * correctly after the bank is edited.
 */
@Entity
@Table(name = "assessment_questions")
@Getter
@Setter
@NoArgsConstructor
public class AssessmentQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assessment_id", nullable = false)
    private Assessment assessment;

    /** 1-based position in the paper. */
    @Column(nullable = false)
    private int position;

    @Column(name = "question_id", nullable = false, length = 60)
    private String questionId;

    @Column(nullable = false, length = 40)
    private String section;

    @Column(nullable = false, length = 60)
    private String topic;

    @Column(nullable = false, length = 20)
    private String difficulty;

    @Column(nullable = false, length = 600)
    private String prompt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "assessment_question_options", joinColumns = @JoinColumn(name = "question_id"))
    @OrderColumn(name = "option_index")
    @Column(name = "option_text", nullable = false, length = 300)
    private List<String> options = new ArrayList<>();

    @Column(name = "answer_index", nullable = false)
    private int answerIndex;

    @Column(length = 600)
    private String explanation;

    /** Null until the candidate picks an option. */
    @Column(name = "chosen_index")
    private Integer chosenIndex;

    @Column(nullable = false)
    private boolean flagged;

    @Column(name = "time_spent_seconds", nullable = false)
    private int timeSpentSeconds;

    public boolean answered() {
        return chosenIndex != null;
    }

    public boolean correct() {
        return chosenIndex != null && chosenIndex == answerIndex;
    }
}
