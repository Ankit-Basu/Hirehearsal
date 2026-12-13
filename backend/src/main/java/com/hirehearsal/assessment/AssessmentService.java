package com.hirehearsal.assessment;

import com.hirehearsal.assessment.AssessmentDtos.AnswerEntry;
import com.hirehearsal.assessment.AssessmentDtos.AssessmentResult;
import com.hirehearsal.assessment.AssessmentDtos.AssessmentSummary;
import com.hirehearsal.assessment.AssessmentDtos.AssessmentView;
import com.hirehearsal.assessment.AssessmentDtos.PaperQuestion;
import com.hirehearsal.assessment.AssessmentDtos.ReviewItem;
import com.hirehearsal.assessment.AssessmentDtos.SectionInfo;
import com.hirehearsal.assessment.AssessmentDtos.SectionRef;
import com.hirehearsal.assessment.AssessmentDtos.SectionScore;
import com.hirehearsal.assessment.AssessmentDtos.StartAssessmentRequest;
import com.hirehearsal.assessment.AssessmentDtos.SubmitAssessmentRequest;
import com.hirehearsal.assessment.McqBank.Picked;
import com.hirehearsal.assessment.McqBankModel.Question;
import com.hirehearsal.interview.dto.InterviewResponses.PageView;
import com.hirehearsal.user.AppUserRepository;
import com.hirehearsal.web.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs timed multiple-choice mock tests. The paper is drawn from {@link McqBank} and copied onto the attempt, the
 * candidate answers in the browser, and the whole sheet is marked in one submit. The answer key never leaves the
 * server until the test is submitted.
 */
@Service
public class AssessmentService {

    private static final Logger log = LoggerFactory.getLogger(AssessmentService.class);

    /** Allowance for the browser's auto-submit to arrive after the clock runs out. */
    static final Duration GRACE = Duration.ofSeconds(60);
    static final double NEGATIVE_MARK = 0.25;

    private final AssessmentRepository assessments;
    private final AppUserRepository users;
    private final McqBank bank;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AssessmentService(AssessmentRepository assessments, AppUserRepository users, McqBank bank,
                             TransactionTemplate tx) {
        this.assessments = assessments;
        this.users = users;
        this.bank = bank;
        this.tx = tx;
        this.clock = Clock.systemUTC();
    }

    public List<SectionInfo> sections() {
        return bank.sections().stream()
                .map(section -> new SectionInfo(section.id(), section.label(), section.blurb(),
                        section.questions().size()))
                .toList();
    }

    public AssessmentView start(StartAssessmentRequest request, String userId) {
        List<String> sectionIds = canonicalSections(request.sections());
        int available = bank.available(sectionIds);
        int count = Math.min(request.questionCount(), available);
        if (count < 1) {
            throw ApiException.badRequest("The chosen sections have no questions.");
        }

        String id = UUID.randomUUID().toString();
        List<Picked> paper = bank.pick(sectionIds, count, new Random(id.hashCode()));
        int minutes = request.durationMinutes() != null ? request.durationMinutes() : Math.max(5, count);
        boolean negative = Boolean.TRUE.equals(request.negativeMarking());

        Assessment saved = tx.execute(status -> {
            Assessment assessment = new Assessment();
            assessment.setId(id);
            if (userId != null) {
                assessment.setOwner(users.findById(userId).orElse(null));
            }
            assessment.setStatus(AssessmentStatus.IN_PROGRESS);
            // Only sections that actually made it onto the paper.
            assessment.setSections(String.join(",", paper.stream().map(Picked::sectionId).distinct().toList()));
            assessment.setDurationSeconds(minutes * 60);
            assessment.setNegativeMarking(negative);
            assessment.setCreatedAt(Instant.now(clock));
            int position = 1;
            for (Picked picked : paper) {
                assessment.add(question(position++, picked));
            }
            return assessments.save(assessment);
        });

        log.info("Assessment {} started: sections={}, questions={}, minutes={}, negative={}", id,
                saved.getSections(), count, minutes, negative);
        return view(saved);
    }

    /** The paper while the test runs, or the marked sheet once it is in. A test left past its time is closed. */
    public AssessmentView get(String id) {
        return tx.execute(status -> {
            Assessment assessment = load(id);
            closeIfAbandoned(assessment);
            return view(assessment);
        });
    }

    public AssessmentView submit(String id, SubmitAssessmentRequest request, String userId) {
        record Outcome(AssessmentView view, boolean late) {
        }

        Outcome outcome = tx.execute(status -> {
            Assessment assessment = load(id);
            assertCanWrite(assessment, userId);
            if (assessment.getStatus() == AssessmentStatus.SUBMITTED) {
                throw ApiException.conflict("This test has already been submitted.");
            }
            if (closeIfAbandoned(assessment)) {
                return new Outcome(null, true);
            }
            record(assessment, request.answers());
            mark(assessment);
            assessments.saveAndFlush(assessment);
            log.info("Assessment {} submitted: score={}/{}", id, assessment.getScore(), assessment.getQuestions().size());
            return new Outcome(view(assessment), false);
        });

        if (outcome.late()) {
            throw ApiException.conflict("Time ran out before these answers arrived, so the test was closed.");
        }
        return outcome.view();
    }

    public PageView<AssessmentSummary> listForUser(String userId, int page, int size) {
        return tx.execute(status -> {
            var result = assessments.findByOwnerIdAndStatusOrderBySubmittedAtDesc(userId, AssessmentStatus.SUBMITTED,
                    PageRequest.of(Math.max(0, page), Math.min(50, Math.max(1, size))));
            return new PageView<>(result.getContent().stream().map(this::summary).toList(), result.getNumber(),
                    result.getSize(), result.getTotalElements(), result.getTotalPages());
        });
    }

    /** Attaches guest tests (taken before signing in) to the user's account. */
    public int claim(String userId, List<String> assessmentIds) {
        if (assessmentIds == null || assessmentIds.isEmpty()) {
            return 0;
        }
        Integer claimed = tx.execute(status -> {
            var user = users.findById(userId)
                    .orElseThrow(() -> ApiException.unauthorized("Your session has expired. Sign in again."));
            List<Assessment> guest = assessments.findByIdInAndOwnerIsNull(assessmentIds);
            guest.forEach(assessment -> assessment.setOwner(user));
            return guest.size();
        });
        return claimed == null ? 0 : claimed;
    }

    // --- marking -------------------------------------------------------------------------------------------

    private void record(Assessment assessment, List<AnswerEntry> answers) {
        Map<Integer, AssessmentQuestion> byPosition = new HashMap<>();
        assessment.getQuestions().forEach(question -> byPosition.put(question.getPosition(), question));

        for (AnswerEntry entry : answers) {
            AssessmentQuestion question = byPosition.get(entry.position());
            if (question == null) {
                throw ApiException.badRequest("Question " + entry.position() + " is not on this paper.");
            }
            Integer chosen = entry.chosenIndex();
            if (chosen != null && chosen >= question.getOptions().size()) {
                throw ApiException.badRequest("Question " + entry.position() + " has no option " + (chosen + 1) + ".");
            }
            question.setChosenIndex(chosen);
            question.setFlagged(Boolean.TRUE.equals(entry.flagged()));
            question.setTimeSpentSeconds(entry.timeSpentSeconds() == null ? 0 : entry.timeSpentSeconds());
        }
    }

    private void mark(Assessment assessment) {
        Instant now = Instant.now(clock);
        int correct = 0;
        int wrong = 0;
        for (AssessmentQuestion question : assessment.getQuestions()) {
            if (question.correct()) {
                correct++;
            } else if (question.answered()) {
                wrong++;
            }
        }
        long elapsed = Duration.between(assessment.getCreatedAt(), now).toSeconds();
        assessment.setStatus(AssessmentStatus.SUBMITTED);
        assessment.setSubmittedAt(now);
        assessment.setTimeTakenSeconds((int) Math.max(0, Math.min(assessment.getDurationSeconds(), elapsed)));
        assessment.setCorrectCount(correct);
        assessment.setWrongCount(wrong);
        assessment.setSkippedCount(assessment.getQuestions().size() - correct - wrong);
        assessment.setScore(marks(correct, wrong, assessment.isNegativeMarking()));
    }

    /** Closes a test whose time (plus grace) ran out with nothing submitted. Returns true if it did. */
    private boolean closeIfAbandoned(Assessment assessment) {
        if (assessment.getStatus() != AssessmentStatus.IN_PROGRESS
                || !Instant.now(clock).isAfter(assessment.deadline().plus(GRACE))) {
            return false;
        }
        mark(assessment);
        assessments.saveAndFlush(assessment);
        return true;
    }

    static double marks(int correct, int wrong, boolean negativeMarking) {
        return negativeMarking ? correct - wrong * NEGATIVE_MARK : correct;
    }

    static int percent(double score, int max) {
        return max == 0 ? 0 : (int) Math.round(Math.max(0, score) * 100.0 / max);
    }

    static String band(int percent) {
        if (percent >= 85) {
            return "Placement ready";
        }
        if (percent >= 70) {
            return "Strong";
        }
        if (percent >= 50) {
            return "Getting there";
        }
        return "Needs practice";
    }

    // --- views ---------------------------------------------------------------------------------------------

    private AssessmentView view(Assessment assessment) {
        boolean submitted = assessment.getStatus() == AssessmentStatus.SUBMITTED;
        long remaining = submitted ? 0
                : Math.max(0, Duration.between(Instant.now(clock), assessment.deadline()).toSeconds());
        List<PaperQuestion> paper = assessment.getQuestions().stream()
                .map(q -> new PaperQuestion(q.getPosition(), q.getSection(), q.getTopic(), q.getDifficulty(),
                        q.getPrompt(), List.copyOf(q.getOptions())))
                .toList();
        return new AssessmentView(assessment.getId(), submitted ? "submitted" : "in_progress",
                sectionRefs(assessment), assessment.getQuestions().size(), assessment.getDurationSeconds(),
                assessment.isNegativeMarking(), assessment.getCreatedAt(), assessment.deadline(), (int) remaining,
                paper, submitted ? result(assessment) : null);
    }

    private AssessmentResult result(Assessment assessment) {
        List<AssessmentQuestion> questions = assessment.getQuestions();
        int max = questions.size();
        double score = assessment.getScore() == null ? 0 : assessment.getScore();
        int percent = percent(score, max);
        int attempted = assessment.getCorrectCount() + assessment.getWrongCount();
        int accuracy = attempted == 0 ? 0 : Math.round(assessment.getCorrectCount() * 100f / attempted);

        Map<String, List<AssessmentQuestion>> bySection = new LinkedHashMap<>();
        questions.forEach(q -> bySection.computeIfAbsent(q.getSection(), key -> new ArrayList<>()).add(q));
        List<SectionScore> sectionScores = bySection.entrySet().stream().map(entry -> {
            List<AssessmentQuestion> list = entry.getValue();
            int right = (int) list.stream().filter(AssessmentQuestion::correct).count();
            int answered = (int) list.stream().filter(AssessmentQuestion::answered).count();
            int miss = answered - right;
            return new SectionScore(entry.getKey(), bank.labelOf(entry.getKey()), list.size(), right, miss,
                    list.size() - answered, marks(right, miss, assessment.isNegativeMarking()),
                    answered == 0 ? 0 : Math.round(right * 100f / answered));
        }).toList();

        Map<String, Integer> misses = new LinkedHashMap<>();
        questions.stream().filter(q -> !q.correct()).forEach(q -> misses.merge(q.getTopic(), 1, Integer::sum));
        List<String> weakTopics = misses.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                .limit(4)
                .map(Map.Entry::getKey)
                .toList();

        List<ReviewItem> review = questions.stream()
                .map(q -> new ReviewItem(q.getPosition(), q.getChosenIndex(), q.getAnswerIndex(), q.correct(),
                        q.isFlagged(), q.getTimeSpentSeconds(), q.getExplanation()))
                .toList();

        return new AssessmentResult(assessment.getSubmittedAt(), assessment.getTimeTakenSeconds(),
                assessment.getTimeTakenSeconds() >= assessment.getDurationSeconds(), assessment.getCorrectCount(),
                assessment.getWrongCount(), assessment.getSkippedCount(), score, max, percent, accuracy,
                band(percent), sectionScores, weakTopics, review);
    }

    private AssessmentSummary summary(Assessment assessment) {
        int max = assessment.getQuestions().size();
        double score = assessment.getScore() == null ? 0 : assessment.getScore();
        int percent = percent(score, max);
        return new AssessmentSummary(assessment.getId(), assessment.getSubmittedAt(), sectionRefs(assessment), max,
                score, max, percent, band(percent));
    }

    private List<SectionRef> sectionRefs(Assessment assessment) {
        return assessment.sectionIds().stream().map(id -> new SectionRef(id, bank.labelOf(id))).toList();
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private List<String> canonicalSections(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return bank.allSectionIds();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (String raw : requested) {
            ids.add(bank.section(raw.trim())
                    .orElseThrow(() -> ApiException.badRequest("'" + raw + "' is not a section of the test bank."))
                    .id());
        }
        return List.copyOf(ids);
    }

    private static AssessmentQuestion question(int position, Picked picked) {
        Question source = picked.question();
        AssessmentQuestion question = new AssessmentQuestion();
        question.setPosition(position);
        question.setQuestionId(source.id());
        question.setSection(picked.sectionId());
        question.setTopic(source.topic());
        question.setDifficulty(source.difficulty());
        question.setPrompt(source.prompt());
        question.setOptions(new ArrayList<>(source.options()));
        question.setAnswerIndex(source.answer());
        question.setExplanation(source.explanation());
        return question;
    }

    private Assessment load(String id) {
        return assessments.findById(id).orElseThrow(() -> ApiException.notFound("Test not found."));
    }

    private static void assertCanWrite(Assessment assessment, String userId) {
        if (assessment.getOwner() != null && !assessment.getOwner().getId().equals(userId)) {
            throw ApiException.forbidden("This test belongs to another account.");
        }
    }
}
