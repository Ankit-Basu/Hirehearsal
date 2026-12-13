package com.hirehearsal.assessment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hirehearsal.assessment.McqBank.Picked;
import com.hirehearsal.assessment.McqBankModel.Question;
import com.hirehearsal.assessment.McqBankModel.Section;
import com.hirehearsal.web.ApiException;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class McqBankTest {

    private final McqBank bank = McqBank.load();

    @Test
    void everyQuestionIsWellFormed() {
        Set<String> ids = new HashSet<>();
        for (Section section : bank.sections()) {
            assertThat(section.questions()).as(section.id()).hasSizeGreaterThanOrEqualTo(10);
            for (Question question : section.questions()) {
                assertThat(ids.add(question.id())).as("duplicate id " + question.id()).isTrue();
                assertThat(question.options()).as(question.id()).hasSize(4).doesNotHaveDuplicates();
                assertThat(question.answer()).as(question.id()).isBetween(0, question.options().size() - 1);
                assertThat(question.difficulty()).isIn("foundation", "core", "stretch");
                assertThat(question.prompt()).hasSizeLessThanOrEqualTo(600);
                assertThat(question.explanation()).isNotBlank().hasSizeLessThanOrEqualTo(600);
            }
        }
    }

    @Test
    void picksEvenlyAcrossSectionsAndGroupsThemInOrder() {
        List<Picked> paper = bank.pick(List.of("logical", "quantitative"), 10, new Random(7));

        assertThat(paper).hasSize(10);
        assertThat(paper.stream().map(p -> p.question().id()).distinct()).hasSize(10);
        assertThat(paper.subList(0, 5)).allMatch(p -> p.sectionId().equals("logical"));
        assertThat(paper.subList(5, 10)).allMatch(p -> p.sectionId().equals("quantitative"));
    }

    @Test
    void aSectionThatRunsDryLeavesItsSlotsToTheOthers() {
        int verbal = bank.section("verbal").orElseThrow().questions().size();
        List<Picked> paper = bank.pick(List.of("verbal", "technical"), 30, new Random(1));

        assertThat(paper).hasSize(30);
        assertThat(paper.stream().filter(p -> p.sectionId().equals("verbal"))).hasSize(verbal);
        assertThat(bank.pick(List.of("verbal"), 40, new Random(1))).hasSize(verbal);
    }

    @Test
    void rejectsUnknownSections() {
        assertThatThrownBy(() -> bank.pick(List.of("astrology"), 5, new Random()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void marksWithAndWithoutNegativeMarking() {
        assertThat(AssessmentService.marks(8, 4, false)).isEqualTo(8.0);
        assertThat(AssessmentService.marks(8, 4, true)).isEqualTo(7.0);
        assertThat(AssessmentService.percent(-2, 10)).isZero();
        assertThat(AssessmentService.percent(7, 10)).isEqualTo(70);
        assertThat(AssessmentService.band(90)).isEqualTo("Placement ready");
        assertThat(AssessmentService.band(49)).isEqualTo("Needs practice");
    }
}
