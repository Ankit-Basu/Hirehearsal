import bankJson from '@shared/mcq-bank.json';
import type {
  AnswerEntry,
  AssessmentResult,
  AssessmentView,
  McqDifficulty,
  PaperQuestion,
  ReviewItem,
  SectionRef,
  SectionScore,
} from '@/lib/types';

/**
 * The mock-test engine in the browser. It marks exactly like `AssessmentService.java`, reading the same
 * `shared/mcq-bank.json`, so a test taken offline scores the same as one marked by the API.
 */

export interface McqQuestion {
  id: string;
  topic: string;
  difficulty: McqDifficulty;
  prompt: string;
  options: string[];
  answer: number;
  explanation: string;
}

export interface McqSection {
  id: string;
  label: string;
  blurb: string;
  questions: McqQuestion[];
}

export const mcqBank = bankJson as unknown as { version: number; sections: McqSection[] };

export const NEGATIVE_MARK = 0.25;
/** Allowance for the auto-submit to arrive after the clock runs out. */
export const GRACE_SECONDS = 60;

/** A question as stored with a local attempt: the paper, the key and what was chosen. */
export interface LocalMcq extends PaperQuestion {
  answerIndex: number;
  explanation: string;
  chosenIndex: number | null;
  flagged: boolean;
  timeSpentSeconds: number;
}

export interface LocalAssessment {
  id: string;
  status: 'in_progress' | 'submitted';
  sections: string[];
  durationSeconds: number;
  negativeMarking: boolean;
  createdAt: string;
  submittedAt: string | null;
  timeTakenSeconds: number;
  questions: LocalMcq[];
}

export function sectionLabel(id: string): string {
  return mcqBank.sections.find(section => section.id === id)?.label ?? id;
}

/** Default timing used by the API too: one minute per question, never under five. */
export function defaultMinutes(count: number): number {
  return Math.max(5, count);
}

function shuffle<T>(items: T[]): T[] {
  const copy = [...items];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

/**
 * Draws `count` questions spread evenly over the sections, then groups them section by section. A section
 * that runs dry leaves its slots to the others rather than repeating a question.
 */
export function pickPaper(sectionIds: string[], count: number): { sectionId: string; question: McqQuestion }[] {
  const pools = sectionIds.map(id => {
    const section = mcqBank.sections.find(item => item.id === id);
    if (!section) throw new Error(`'${id}' is not a section of the test bank.`);
    return { id: section.id, queue: shuffle(section.questions) };
  });

  const picked: { sectionId: string; question: McqQuestion }[] = [];
  while (picked.length < count) {
    let tookOne = false;
    for (const pool of pools) {
      if (picked.length === count) break;
      const question = pool.queue.shift();
      if (question) {
        picked.push({ sectionId: pool.id, question });
        tookOne = true;
      }
    }
    if (!tookOne) break;
  }

  const order = pools.map(pool => pool.id);
  return picked.sort((a, b) => order.indexOf(a.sectionId) - order.indexOf(b.sectionId));
}

export function marks(correct: number, wrong: number, negativeMarking: boolean): number {
  return negativeMarking ? correct - wrong * NEGATIVE_MARK : correct;
}

export function percentOf(score: number, max: number): number {
  return max === 0 ? 0 : Math.round((Math.max(0, score) * 100) / max);
}

export function bandOf(percent: number): string {
  if (percent >= 85) return 'Placement ready';
  if (percent >= 70) return 'Strong';
  if (percent >= 50) return 'Getting there';
  return 'Needs practice';
}

const isAnswered = (q: LocalMcq) => q.chosenIndex != null;
const isCorrect = (q: LocalMcq) => q.chosenIndex != null && q.chosenIndex === q.answerIndex;

/** Applies an answer sheet to a local attempt. */
export function recordAnswers(test: LocalAssessment, answers: AnswerEntry[]): void {
  for (const entry of answers) {
    const question = test.questions.find(q => q.position === entry.position);
    if (!question) continue;
    question.chosenIndex =
      entry.chosenIndex != null && entry.chosenIndex < question.options.length ? entry.chosenIndex : null;
    question.flagged = entry.flagged;
    question.timeSpentSeconds = Math.max(0, Math.round(entry.timeSpentSeconds));
  }
}

export function markTest(test: LocalAssessment, now = new Date()): void {
  const elapsed = Math.round((now.getTime() - new Date(test.createdAt).getTime()) / 1000);
  test.status = 'submitted';
  test.submittedAt = now.toISOString();
  test.timeTakenSeconds = Math.max(0, Math.min(test.durationSeconds, elapsed));
}

export function deadlineOf(test: LocalAssessment): Date {
  return new Date(new Date(test.createdAt).getTime() + test.durationSeconds * 1000);
}

function resultOf(test: LocalAssessment): AssessmentResult {
  const questions = test.questions;
  const correct = questions.filter(isCorrect).length;
  const answered = questions.filter(isAnswered).length;
  const wrong = answered - correct;
  const max = questions.length;
  const score = marks(correct, wrong, test.negativeMarking);
  const percent = percentOf(score, max);

  const bySection = new Map<string, LocalMcq[]>();
  for (const q of questions) {
    bySection.set(q.section, [...(bySection.get(q.section) ?? []), q]);
  }
  const sections: SectionScore[] = [...bySection.entries()].map(([id, list]) => {
    const right = list.filter(isCorrect).length;
    const attempted = list.filter(isAnswered).length;
    return {
      id,
      label: sectionLabel(id),
      total: list.length,
      correct: right,
      wrong: attempted - right,
      skipped: list.length - attempted,
      score: marks(right, attempted - right, test.negativeMarking),
      accuracy: attempted === 0 ? 0 : Math.round((right * 100) / attempted),
    };
  });

  const misses = new Map<string, number>();
  for (const q of questions.filter(item => !isCorrect(item))) {
    misses.set(q.topic, (misses.get(q.topic) ?? 0) + 1);
  }
  const weakTopics = [...misses.entries()]
    .sort((a, b) => b[1] - a[1])
    .slice(0, 4)
    .map(([topic]) => topic);

  const review: ReviewItem[] = questions.map(q => ({
    position: q.position,
    chosenIndex: q.chosenIndex,
    answerIndex: q.answerIndex,
    correct: isCorrect(q),
    flagged: q.flagged,
    timeSpentSeconds: q.timeSpentSeconds,
    explanation: q.explanation,
  }));

  return {
    submittedAt: test.submittedAt ?? new Date().toISOString(),
    timeTakenSeconds: test.timeTakenSeconds,
    timedOut: test.timeTakenSeconds >= test.durationSeconds,
    correct,
    wrong,
    skipped: max - answered,
    score,
    maxScore: max,
    percent,
    accuracy: answered === 0 ? 0 : Math.round((correct * 100) / answered),
    band: bandOf(percent),
    sections,
    weakTopics,
    review,
  };
}

export function viewOf(test: LocalAssessment, now = new Date()): AssessmentView {
  const submitted = test.status === 'submitted';
  const deadline = deadlineOf(test);
  const sections: SectionRef[] = test.sections.map(id => ({ id, label: sectionLabel(id) }));
  return {
    id: test.id,
    status: test.status,
    sections,
    questionCount: test.questions.length,
    durationSeconds: test.durationSeconds,
    negativeMarking: test.negativeMarking,
    createdAt: test.createdAt,
    deadline: deadline.toISOString(),
    remainingSeconds: submitted ? 0 : Math.max(0, Math.floor((deadline.getTime() - now.getTime()) / 1000)),
    questions: test.questions.map(q => ({
      position: q.position,
      section: q.section,
      topic: q.topic,
      difficulty: q.difficulty,
      prompt: q.prompt,
      options: [...q.options],
    })),
    result: submitted ? resultOf(test) : null,
  };
}

/** A short spoken debrief from Ora, built from the result rather than a model so it works offline. */
export function debriefOf(result: AssessmentResult): string {
  const best = [...result.sections].sort((a, b) => b.accuracy - a.accuracy)[0];
  const worst = [...result.sections].sort((a, b) => a.accuracy - b.accuracy)[0];
  const parts: string[] = [];

  if (result.percent >= 85) {
    parts.push(`That is placement-ready work: ${result.correct} of ${result.maxScore} correct.`);
  } else if (result.percent >= 50) {
    parts.push(`A solid base: ${result.correct} of ${result.maxScore} correct, and room to push higher.`);
  } else {
    parts.push(`${result.correct} of ${result.maxScore} correct. That is a starting line, not a verdict.`);
  }

  if (best && worst && best.id !== worst.id) {
    parts.push(`${best.label} was your strongest section; ${worst.label} needs the most work.`);
  }
  if (result.wrong > result.correct && result.wrong > 0) {
    parts.push('You answered more questions wrong than right, so slow down and eliminate options before committing.');
  } else if (result.skipped > result.maxScore / 3) {
    parts.push('You left a lot blank. Attempt the quick wins first and come back to the hard ones.');
  } else if (result.accuracy >= 80 && result.skipped > 0) {
    parts.push('Your accuracy is high, so you can afford to attempt more of the questions you skipped.');
  }
  if (result.weakTopics.length > 0) {
    parts.push(`Revise ${result.weakTopics.slice(0, 2).join(' and ')} next, then take another test.`);
  }
  return parts.join(' ');
}
