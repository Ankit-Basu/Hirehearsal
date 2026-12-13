import {
  deadlineOf,
  defaultMinutes,
  GRACE_SECONDS,
  markTest,
  mcqBank,
  pickPaper,
  recordAnswers,
  viewOf,
  type LocalAssessment,
} from '@/lib/engine/mcq';
import { KEYS, readJson, writeJson } from '@/lib/storage';
import type { AnswerEntry, AssessmentView, StartAssessmentRequest } from '@/lib/types';
import { ApiError } from './client';

/** Mock tests run entirely in the browser, marked by the same rules as the API. */

const MAX_STORED = 20;

function loadAll(): Record<string, LocalAssessment> {
  return readJson<Record<string, LocalAssessment>>(KEYS.tests, {});
}

function save(test: LocalAssessment): void {
  const all = loadAll();
  all[test.id] = test;
  const kept = Object.values(all)
    .sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime())
    .slice(0, MAX_STORED);
  writeJson(KEYS.tests, Object.fromEntries(kept.map(item => [item.id, item])));
}

function load(id: string): LocalAssessment {
  const test = loadAll()[id];
  if (!test) {
    throw new ApiError(404, 'Not found', 'This test is not stored on this device.');
  }
  return test;
}

function abandoned(test: LocalAssessment, now: Date): boolean {
  return test.status === 'in_progress' && now.getTime() > deadlineOf(test).getTime() + GRACE_SECONDS * 1000;
}

export const localTests = {
  async start(request: StartAssessmentRequest): Promise<AssessmentView> {
    const known = mcqBank.sections.map(section => section.id);
    const unknown = request.sections.find(id => !known.includes(id));
    if (unknown) {
      throw new ApiError(400, 'Bad request', `'${unknown}' is not a section of the test bank.`);
    }
    const sectionIds = request.sections.length > 0 ? [...new Set(request.sections)] : known;
    const paper = pickPaper(sectionIds, request.questionCount);
    if (paper.length === 0) {
      throw new ApiError(400, 'Bad request', 'The chosen sections have no questions.');
    }

    const minutes = request.durationMinutes ?? defaultMinutes(paper.length);
    const test: LocalAssessment = {
      id: `local-test-${crypto.randomUUID()}`,
      status: 'in_progress',
      sections: [...new Set(paper.map(item => item.sectionId))],
      durationSeconds: minutes * 60,
      negativeMarking: request.negativeMarking,
      createdAt: new Date().toISOString(),
      submittedAt: null,
      timeTakenSeconds: 0,
      questions: paper.map(({ sectionId, question }, index) => ({
        position: index + 1,
        section: sectionId,
        topic: question.topic,
        difficulty: question.difficulty,
        prompt: question.prompt,
        options: [...question.options],
        answerIndex: question.answer,
        explanation: question.explanation,
        chosenIndex: null,
        flagged: false,
        timeSpentSeconds: 0,
      })),
    };
    save(test);
    return viewOf(test);
  },

  async get(id: string): Promise<AssessmentView> {
    const test = load(id);
    const now = new Date();
    if (abandoned(test, now)) {
      markTest(test, now);
      save(test);
    }
    return viewOf(test, now);
  },

  async submit(id: string, answers: AnswerEntry[]): Promise<AssessmentView> {
    const test = load(id);
    const now = new Date();
    if (test.status === 'submitted') {
      throw new ApiError(409, 'Conflict', 'This test has already been submitted.');
    }
    if (abandoned(test, now)) {
      markTest(test, now);
      save(test);
      throw new ApiError(409, 'Conflict', 'Time ran out before these answers arrived, so the test was closed.');
    }
    recordAnswers(test, answers);
    markTest(test, now);
    save(test);
    return viewOf(test, now);
  },
};
