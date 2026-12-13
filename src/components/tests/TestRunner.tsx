'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import { ArrowLeft, ArrowRight, Flag, Send, Timer } from 'lucide-react';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Chip, Kbd } from '@/components/ui/Controls';
import { Dialog } from '@/components/ui/Dialog';
import { EmptyState, GlassCard } from '@/components/ui/Surface';
import { useToast } from '@/components/ui/Toast';
import { api, ApiError, isLocalId } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { cn } from '@/lib/cn';
import { useEngine } from '@/lib/engine-status';
import { formatClock } from '@/lib/format';
import { KEYS, readJson, removeKey, writeJson } from '@/lib/storage';
import { rememberTest } from '@/lib/test-history';
import type { AnswerEntry, AssessmentView } from '@/lib/types';
import { TestResult } from './TestResult';

type Phase = 'loading' | 'error' | 'running' | 'submitting' | 'result';

interface Mark {
  chosen: number | null;
  flagged: boolean;
  seconds: number;
}

interface Draft {
  current: number;
  marks: Record<number, Mark>;
}

const LETTERS = ['A', 'B', 'C', 'D', 'E', 'F'];
const EMPTY: Mark = { chosen: null, flagged: false, seconds: 0 };

export function TestRunner({ id }: { id: string }) {
  const { notify } = useToast();
  const { online, state } = useEngine();
  const { token } = useAuth();

  const [phase, setPhase] = useState<Phase>('loading');
  const [view, setView] = useState<AssessmentView | null>(null);
  const [draft, setDraft] = useState<Draft>({ current: 1, marks: {} });
  const [remaining, setRemaining] = useState(0);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const endsAt = useRef(0);
  const visitStartedAt = useRef(0);
  const draftRef = useRef(draft);
  const submittingRef = useRef(false);

  const draftKey = `${KEYS.testDraft}${id}`;

  const showResult = useCallback(
    (loaded: AssessmentView) => {
      rememberTest(loaded, isLocalId(loaded.id) ? 'local' : 'api');
      removeKey(draftKey);
      setView(loaded);
      setPhase('result');
    },
    [draftKey],
  );

  // ── Load the test, and pick up a half-finished sheet from this browser ──
  useEffect(() => {
    if (state === 'checking' && !isLocalId(id)) return;
    let cancelled = false;
    api
      .test({ online, token }, id)
      .then(loaded => {
        if (cancelled) return;
        if (loaded.status === 'submitted') {
          showResult(loaded);
          return;
        }
        const saved = readJson<Draft | null>(draftKey, null);
        setDraft(saved ?? { current: 1, marks: {} });
        endsAt.current = Date.now() + loaded.remainingSeconds * 1000;
        setRemaining(loaded.remainingSeconds);
        visitStartedAt.current = Date.now();
        setView(loaded);
        setPhase('running');
      })
      .catch((caught: unknown) => {
        if (cancelled) return;
        setError(
          caught instanceof ApiError && caught.status === 404
            ? 'This test could not be found. It may have been taken on another device.'
            : 'Could not load this test. Check that the API is running, then try again.',
        );
        setPhase('error');
      });
    return () => {
      cancelled = true;
    };
  }, [id, online, token, state, draftKey, showResult]);

  // Persist every change so a refresh never loses an answer.
  useEffect(() => {
    draftRef.current = draft;
    if (phase === 'running') writeJson(draftKey, draft);
  }, [draft, phase, draftKey]);

  /** The marks with the time on the open question added in. */
  const settledMarks = useCallback((): Record<number, Mark> => {
    const { current, marks } = draftRef.current;
    const spent = Math.round((Date.now() - visitStartedAt.current) / 1000);
    visitStartedAt.current = Date.now();
    const mark = marks[current] ?? EMPTY;
    return { ...marks, [current]: { ...mark, seconds: mark.seconds + spent } };
  }, []);

  const submit = useCallback(
    async (auto = false) => {
      if (!view || submittingRef.current) return;
      submittingRef.current = true;
      setConfirmOpen(false);
      setPhase('submitting');

      const marks = settledMarks();
      const answers: AnswerEntry[] = view.questions.map(question => {
        const mark = marks[question.position] ?? EMPTY;
        return {
          position: question.position,
          chosenIndex: mark.chosen,
          flagged: mark.flagged,
          timeSpentSeconds: Math.min(7200, mark.seconds),
        };
      });

      try {
        const marked = await api.submitTest({ online, token }, view.id, answers);
        if (auto) notify({ title: "Time's up", description: 'Your answers were submitted automatically.' });
        showResult(marked);
      } catch (caught) {
        if (caught instanceof ApiError && caught.status === 409) {
          try {
            const reloaded = await api.test({ online, token }, view.id);
            if (reloaded.status === 'submitted') {
              notify({ title: 'This test is closed', description: caught.message, tone: 'error' });
              showResult(reloaded);
              return;
            }
          } catch {
            // Fall through to the generic error below.
          }
        }
        submittingRef.current = false;
        setDraft(current => ({ ...current, marks }));
        setPhase('running');
        notify({
          title: 'Could not submit',
          description: caught instanceof ApiError ? caught.message : 'Check your connection and try again.',
          tone: 'error',
        });
      }
    },
    [view, online, token, notify, showResult, settledMarks],
  );

  // ── The clock ─────────────────────────────────────────────────────
  useEffect(() => {
    if (phase !== 'running') return;
    const tick = () => {
      const left = Math.max(0, Math.round((endsAt.current - Date.now()) / 1000));
      setRemaining(left);
      if (left === 0) void submit(true);
    };
    tick();
    const timer = setInterval(tick, 500);
    return () => clearInterval(timer);
  }, [phase, submit]);

  const goTo = useCallback((position: number) => {
    const current = draftRef.current;
    if (position === current.current) return;
    const spent = Math.round((Date.now() - visitStartedAt.current) / 1000);
    visitStartedAt.current = Date.now();
    const mark = current.marks[current.current] ?? EMPTY;
    const next: Draft = {
      current: position,
      marks: { ...current.marks, [current.current]: { ...mark, seconds: mark.seconds + spent } },
    };
    draftRef.current = next;
    setDraft(next);
  }, []);

  const choose = useCallback((index: number) => {
    setDraft(current => {
      const mark = current.marks[current.current] ?? EMPTY;
      // Choosing the same option again clears it, so a guess can be taken back.
      const chosen = mark.chosen === index ? null : index;
      return { ...current, marks: { ...current.marks, [current.current]: { ...mark, chosen } } };
    });
  }, []);

  const toggleFlag = useCallback(() => {
    setDraft(current => {
      const mark = current.marks[current.current] ?? EMPTY;
      return { ...current, marks: { ...current.marks, [current.current]: { ...mark, flagged: !mark.flagged } } };
    });
  }, []);

  // ── Keyboard: A-D or 1-4 to answer, arrows to move, F to flag ───────
  useEffect(() => {
    if (phase !== 'running' || !view) return;
    const onKey = (event: KeyboardEvent) => {
      if (confirmOpen || event.metaKey || event.ctrlKey || event.altKey) return;
      const target = event.target as HTMLElement | null;
      if (target && ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName)) return;

      const question = view.questions[draftRef.current.current - 1];
      const key = event.key.toLowerCase();
      const letter = LETTERS.findIndex(item => item.toLowerCase() === key);
      const digit = Number.parseInt(key, 10) - 1;
      const option = letter >= 0 ? letter : Number.isNaN(digit) ? -1 : digit;

      if (question && option >= 0 && option < question.options.length) {
        choose(option);
      } else if (key === 'arrowright' || key === 'n') {
        goTo(Math.min(view.questions.length, draftRef.current.current + 1));
      } else if (key === 'arrowleft' || key === 'p') {
        goTo(Math.max(1, draftRef.current.current - 1));
      } else if (key === 'f') {
        toggleFlag();
      } else {
        return;
      }
      event.preventDefault();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [phase, view, confirmOpen, choose, goTo, toggleFlag]);

  if (phase === 'loading') {
    return <p className="py-24 text-center text-sm text-muted">Loading the test…</p>;
  }
  if (phase === 'error' || !view) {
    return (
      <GlassCard className="mx-auto max-w-lg">
        <EmptyState
          title="Test unavailable"
          description={error ?? undefined}
          action={
            <ButtonLink href="/tests" variant="primary">
              Back to mock tests
            </ButtonLink>
          }
        />
      </GlassCard>
    );
  }
  if (phase === 'result' && view.result) {
    return <TestResult view={view} />;
  }

  const question = view.questions[draft.current - 1] ?? view.questions[0];
  const mark = draft.marks[question.position] ?? EMPTY;
  const answered = view.questions.filter(q => draft.marks[q.position]?.chosen != null).length;
  const flagged = view.questions.filter(q => draft.marks[q.position]?.flagged).length;
  const sectionLabel = view.sections.find(section => section.id === question.section)?.label ?? question.section;
  const lowTime = remaining <= 60;
  const isLast = question.position === view.questions.length;

  return (
    <div className="mx-auto max-w-5xl">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <p className="text-xs font-semibold uppercase tracking-[0.18em] text-mint/80">Mock test</p>
          <h1 className="truncate text-lg font-semibold text-fg">
            {view.sections.map(section => section.label).join(' · ')}
          </h1>
        </div>
        <div
          className={cn(
            'glass flex items-center gap-2 rounded-2xl px-4 py-2 font-mono text-xl tabular-nums',
            lowTime ? 'text-rose' : 'text-fg',
          )}
          role="timer"
          aria-label={`${formatClock(remaining)} remaining`}
        >
          <Timer className="size-5" aria-hidden />
          {formatClock(remaining)}
        </div>
      </div>

      <div className="grid gap-5 lg:grid-cols-[1fr_17rem]">
        <GlassCard strong className="p-6">
          <div className="flex flex-wrap items-center gap-2 text-xs">
            <Chip tone="iris">
              Question {question.position} of {view.questions.length}
            </Chip>
            <Chip>{sectionLabel}</Chip>
            <Chip>{question.topic}</Chip>
          </div>

          <p className="mt-5 whitespace-pre-line text-pretty text-lg leading-relaxed text-fg">{question.prompt}</p>

          <div className="mt-6 space-y-3" role="radiogroup" aria-label="Options">
            {question.options.map((option, index) => {
              const selected = mark.chosen === index;
              return (
                <button
                  key={`${question.position}-${index}`}
                  type="button"
                  role="radio"
                  aria-checked={selected}
                  onClick={() => choose(index)}
                  className={cn(
                    'flex w-full items-center gap-4 rounded-2xl border px-4 py-3 text-left text-sm transition',
                    selected
                      ? 'border-mint/60 bg-mint/12 text-fg shadow-[0_0_18px_-8px_var(--color-mint)]'
                      : 'border-white/10 bg-white/[0.03] text-muted hover:border-white/25 hover:text-fg',
                  )}
                >
                  <span
                    className={cn(
                      'grid size-8 shrink-0 place-items-center rounded-xl border font-mono text-xs font-semibold',
                      selected ? 'border-mint/60 bg-mint/20 text-mint' : 'border-white/15 text-subtle',
                    )}
                  >
                    {LETTERS[index]}
                  </span>
                  <span className="min-w-0 flex-1">{option}</span>
                </button>
              );
            })}
          </div>

          <div className="mt-6 flex flex-wrap items-center justify-between gap-3 border-t border-white/10 pt-5">
            <div className="flex gap-2">
              <Button
                variant="ghost"
                size="sm"
                disabled={question.position === 1}
                onClick={() => goTo(question.position - 1)}
              >
                <ArrowLeft className="size-4" /> Previous
              </Button>
              <Button
                variant={mark.flagged ? 'glass' : 'ghost'}
                size="sm"
                onClick={toggleFlag}
                aria-pressed={mark.flagged}
                className={mark.flagged ? 'text-amber' : undefined}
              >
                <Flag className="size-4" /> {mark.flagged ? 'Flagged' : 'Flag for review'}
              </Button>
            </div>
            {isLast ? (
              <Button variant="primary" size="sm" onClick={() => setConfirmOpen(true)}>
                Finish <Send className="size-4" />
              </Button>
            ) : (
              <Button variant="primary" size="sm" onClick={() => goTo(question.position + 1)}>
                Next <ArrowRight className="size-4" />
              </Button>
            )}
          </div>
        </GlassCard>

        <aside className="space-y-4">
          <GlassCard className="p-4">
            <div className="flex items-center justify-between text-xs text-subtle">
              <span>
                {answered}/{view.questions.length} answered
              </span>
              {flagged > 0 && <span className="text-amber">{flagged} flagged</span>}
            </div>
            <div className="mt-3 grid grid-cols-5 gap-2" aria-label="Question palette">
              {view.questions.map(item => {
                const itemMark = draft.marks[item.position];
                const current = item.position === question.position;
                return (
                  <button
                    key={item.position}
                    type="button"
                    onClick={() => goTo(item.position)}
                    aria-label={`Question ${item.position}${itemMark?.chosen != null ? ', answered' : ''}${itemMark?.flagged ? ', flagged' : ''}`}
                    aria-current={current ? 'step' : undefined}
                    className={cn(
                      'relative grid aspect-square place-items-center rounded-xl border font-mono text-xs transition',
                      itemMark?.chosen != null
                        ? 'border-mint/40 bg-mint/15 text-mint'
                        : 'border-white/10 bg-white/[0.03] text-subtle hover:text-fg',
                      current && 'ring-2 ring-iris/70',
                    )}
                  >
                    {item.position}
                    {itemMark?.flagged && (
                      <span className="absolute -right-0.5 -top-0.5 size-2 rounded-full bg-amber" aria-hidden />
                    )}
                  </button>
                );
              })}
            </div>
            <Button
              variant="glass"
              className="mt-4 w-full"
              loading={phase === 'submitting'}
              onClick={() => setConfirmOpen(true)}
            >
              Submit test
            </Button>
          </GlassCard>

          <GlassCard className="hidden p-4 text-xs leading-relaxed text-subtle lg:block">
            <p>
              <Kbd>A</Kbd>–<Kbd>D</Kbd> answer · <Kbd>←</Kbd> <Kbd>→</Kbd> move · <Kbd>F</Kbd> flag
            </p>
            <p className="mt-2">
              {view.negativeMarking
                ? 'Negative marking is on: a wrong answer costs a quarter mark, a blank costs nothing.'
                : 'No negative marking: a guess never costs you.'}
            </p>
            <p className="mt-2">Click a chosen option again to clear it. Your answers are saved as you go.</p>
          </GlassCard>
        </aside>
      </div>

      <Dialog
        open={confirmOpen}
        onClose={() => setConfirmOpen(false)}
        title="Submit the test?"
        description={
          answered === view.questions.length
            ? `You have answered all ${view.questions.length} questions.`
            : `${view.questions.length - answered} question${view.questions.length - answered === 1 ? ' is' : 's are'} still blank${flagged > 0 ? ` and ${flagged} flagged` : ''}. You cannot change answers after submitting.`
        }
        footer={
          <>
            <Button variant="ghost" onClick={() => setConfirmOpen(false)}>
              Keep going
            </Button>
            <Button variant="primary" onClick={() => void submit()}>
              Submit
            </Button>
          </>
        }
      />
    </div>
  );
}
