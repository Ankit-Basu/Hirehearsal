import type { AssessmentSummary, AssessmentView } from '@/lib/types';
import { KEYS, readJson, writeJson } from './storage';

/** A local index of mock tests taken on this device, so guests see their history and can claim it later. */
export interface TestHistoryEntry extends AssessmentSummary {
  source: 'api' | 'local';
}

const MAX_ENTRIES = 40;

export function listTests(): TestHistoryEntry[] {
  return readJson<TestHistoryEntry[]>(KEYS.testHistory, []).sort(
    (a, b) => new Date(b.submittedAt).getTime() - new Date(a.submittedAt).getTime(),
  );
}

export function rememberTest(view: AssessmentView, source: 'api' | 'local'): void {
  if (!view.result) return;
  const entry: TestHistoryEntry = {
    id: view.id,
    source,
    submittedAt: view.result.submittedAt,
    sections: view.sections,
    questionCount: view.questionCount,
    score: view.result.score,
    maxScore: view.result.maxScore,
    percent: view.result.percent,
    band: view.result.band,
  };
  const rest = readJson<TestHistoryEntry[]>(KEYS.testHistory, []).filter(item => item.id !== view.id);
  writeJson(KEYS.testHistory, [entry, ...rest].slice(0, MAX_ENTRIES));
}

/** Server-side tests taken as a guest, which a fresh account can claim. */
export function claimableTestIds(): string[] {
  return listTests()
    .filter(entry => entry.source === 'api')
    .map(entry => entry.id)
    .slice(0, 50);
}
