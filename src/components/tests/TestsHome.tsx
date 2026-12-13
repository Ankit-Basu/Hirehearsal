'use client';

import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useEffect, useMemo, useState } from 'react';
import { ArrowRight, Clock, ListChecks, MinusCircle, Timer } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Chip, Segmented, Switch } from '@/components/ui/Controls';
import { EmptyState, GlassCard, SectionHeading } from '@/components/ui/Surface';
import { useToast } from '@/components/ui/Toast';
import { api, ApiError, remote } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { cn } from '@/lib/cn';
import { useEngine } from '@/lib/engine-status';
import { mcqBank } from '@/lib/engine/mcq';
import { formatRelative, scoreColor } from '@/lib/format';
import { KEYS, readJson, writeJson } from '@/lib/storage';
import { listTests, type TestHistoryEntry } from '@/lib/test-history';

type Pace = 'relaxed' | 'standard' | 'sprint';

const PACES: Record<Pace, { label: string; perQuestion: number; hint: string }> = {
  relaxed: { label: 'Relaxed', perQuestion: 1.5, hint: '90 s a question' },
  standard: { label: 'Standard', perQuestion: 1, hint: '60 s a question, like most placement tests' },
  sprint: { label: 'Sprint', perQuestion: 2 / 3, hint: '40 s a question' },
};

const COUNTS = [10, 20, 30] as const;

interface Setup {
  sections: string[];
  count: (typeof COUNTS)[number];
  pace: Pace;
  negative: boolean;
}

const DEFAULT_SETUP: Setup = {
  sections: mcqBank.sections.map(section => section.id),
  count: 20,
  pace: 'standard',
  negative: false,
};

export function minutesFor(count: number, pace: Pace): number {
  return Math.min(90, Math.max(5, Math.round(count * PACES[pace].perQuestion)));
}

export function TestsHome() {
  const router = useRouter();
  const { notify } = useToast();
  const { online, state } = useEngine();
  const { token } = useAuth();

  const [setup, setSetup] = useState<Setup>(DEFAULT_SETUP);
  const [starting, setStarting] = useState(false);
  const [history, setHistory] = useState<TestHistoryEntry[]>([]);

  useEffect(() => {
    const saved = readJson<Partial<Setup>>(KEYS.testSetup, {});
    const known = new Set(mcqBank.sections.map(section => section.id));
    // eslint-disable-next-line react-hooks/set-state-in-effect -- browser storage is read after mount so server and client HTML match
    setSetup(current => ({
      ...current,
      ...saved,
      sections: (saved.sections ?? current.sections).filter(id => known.has(id)),
    }));
    setHistory(listTests());
  }, []);

  // Signed-in candidates also see tests taken on other devices.
  useEffect(() => {
    if (!token || !online) return;
    let cancelled = false;
    remote
      .myTests(token, 0, 10)
      .then(page => {
        if (cancelled) return;
        setHistory(current => {
          const byId = new Map(current.map(entry => [entry.id, entry]));
          page.items.forEach(item => byId.set(item.id, { ...item, source: 'api' }));
          return [...byId.values()].sort(
            (a, b) => new Date(b.submittedAt).getTime() - new Date(a.submittedAt).getTime(),
          );
        });
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [token, online]);

  const update = (patch: Partial<Setup>) => {
    setSetup(current => {
      const next = { ...current, ...patch };
      writeJson(KEYS.testSetup, next);
      return next;
    });
  };

  const toggleSection = (id: string) => {
    const has = setup.sections.includes(id);
    // Keep the bank's order so the paper reads quantitative → technical.
    const next = mcqBank.sections
      .map(section => section.id)
      .filter(sectionId => (sectionId === id ? !has : setup.sections.includes(sectionId)));
    update({ sections: next });
  };

  const available = useMemo(
    () =>
      mcqBank.sections
        .filter(section => setup.sections.includes(section.id))
        .reduce((total, section) => total + section.questions.length, 0),
    [setup.sections],
  );
  const questionCount = Math.min(setup.count, available);
  const minutes = minutesFor(questionCount, setup.pace);

  const start = async () => {
    if (setup.sections.length === 0) return;
    setStarting(true);
    try {
      const view = await api.startTest(
        { online, token },
        {
          sections: setup.sections,
          questionCount,
          durationMinutes: minutes,
          negativeMarking: setup.negative,
        },
      );
      router.push(`/tests/${view.id}`);
    } catch (error) {
      notify({
        title: 'Could not start the test',
        description: error instanceof ApiError ? error.message : 'Something went wrong. Try again.',
        tone: 'error',
      });
      setStarting(false);
    }
  };

  return (
    <div className="mx-auto max-w-5xl">
      <SectionHeading
        eyebrow="Mock tests"
        title="The written round, before the interview"
        description="Most placement drives open with a timed aptitude and technical MCQ test. Take one here, then let Ora walk you through what to revise."
      />

      <div className="mt-8 grid gap-6 lg:grid-cols-[1.4fr_1fr]">
        <GlassCard strong className="p-6">
          <h2 className="text-sm font-semibold uppercase tracking-wider text-subtle">Sections</h2>
          <div className="mt-3 grid gap-3 sm:grid-cols-2">
            {mcqBank.sections.map(section => {
              const selected = setup.sections.includes(section.id);
              return (
                <button
                  key={section.id}
                  type="button"
                  role="checkbox"
                  aria-checked={selected}
                  onClick={() => toggleSection(section.id)}
                  className={cn(
                    'rounded-2xl border p-4 text-left transition',
                    selected
                      ? 'border-mint/50 bg-mint/10 shadow-[0_0_18px_-8px_var(--color-mint)]'
                      : 'border-white/10 bg-white/[0.03] hover:border-white/20',
                  )}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-sm font-semibold text-fg">{section.label}</span>
                    <span className="font-mono text-xs text-subtle">{section.questions.length}</span>
                  </div>
                  <p className="mt-1 text-xs leading-relaxed text-muted">{section.blurb}</p>
                </button>
              );
            })}
          </div>

          <h2 className="mt-6 text-sm font-semibold uppercase tracking-wider text-subtle">Questions</h2>
          <Segmented
            className="mt-3"
            ariaLabel="Number of questions"
            options={COUNTS.map(count => ({ value: count, label: `${count}` }))}
            value={setup.count}
            onChange={count => update({ count })}
          />
          {available < setup.count && setup.sections.length > 0 && (
            <p className="mt-2 text-xs text-amber">
              These sections hold {available} questions, so the paper will have {available}.
            </p>
          )}

          <h2 className="mt-6 text-sm font-semibold uppercase tracking-wider text-subtle">Pace</h2>
          <Segmented
            className="mt-3"
            ariaLabel="Time per question"
            options={(Object.keys(PACES) as Pace[]).map(pace => ({
              value: pace,
              label: PACES[pace].label,
              title: PACES[pace].hint,
            }))}
            value={setup.pace}
            onChange={pace => update({ pace })}
          />
          <p className="mt-2 text-xs text-subtle">{PACES[setup.pace].hint}</p>

          <div className="mt-6">
            <Switch
              checked={setup.negative}
              onChange={negative => update({ negative })}
              label="Negative marking"
              description="A wrong answer costs a quarter mark, as in many company tests. Leaving it blank costs nothing."
            />
          </div>

          <div className="mt-6 flex flex-wrap items-center justify-between gap-4 border-t border-white/10 pt-5">
            <div className="flex flex-wrap gap-2 text-xs text-muted">
              <Chip>
                <ListChecks className="size-3.5" /> {questionCount} questions
              </Chip>
              <Chip>
                <Timer className="size-3.5" /> {minutes} minutes
              </Chip>
              {setup.negative && (
                <Chip tone="rose">
                  <MinusCircle className="size-3.5" /> −0.25 per wrong
                </Chip>
              )}
            </div>
            <Button
              variant="primary"
              size="lg"
              loading={starting}
              disabled={setup.sections.length === 0 || state === 'checking'}
              onClick={start}
            >
              Start the test <ArrowRight className="size-4" />
            </Button>
          </div>
          {setup.sections.length === 0 && <p className="mt-2 text-xs text-rose">Pick at least one section.</p>}
        </GlassCard>

        <GlassCard className="p-6">
          <h2 className="text-sm font-semibold uppercase tracking-wider text-subtle">Recent tests</h2>
          {history.length === 0 ? (
            <EmptyState
              icon={<Clock className="size-8" />}
              title="No tests yet"
              description="Your scores and section breakdowns will collect here."
            />
          ) : (
            <ul className="mt-3 space-y-2">
              {history.slice(0, 8).map(entry => (
                <li key={entry.id}>
                  <Link
                    href={`/tests/${entry.id}`}
                    className="flex items-center justify-between gap-3 rounded-2xl border border-white/5 bg-white/[0.03] p-3 transition hover:border-white/15"
                  >
                    <div className="min-w-0">
                      <p className="truncate text-sm font-medium text-fg">
                        {entry.sections.map(section => section.label).join(' · ') || 'Mock test'}
                      </p>
                      <p className="mt-0.5 text-xs text-subtle">
                        {formatRelative(entry.submittedAt)} · {entry.questionCount} questions · {entry.band}
                      </p>
                    </div>
                    <span
                      className="font-mono text-lg font-semibold tabular-nums"
                      style={{ color: scoreColor(entry.percent / 10) }}
                    >
                      {entry.percent}%
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
          <p className="mt-4 text-xs leading-relaxed text-subtle">
            {token
              ? 'Tests are saved to your account.'
              : 'Tests are kept in this browser. Create an account to keep them everywhere.'}
          </p>
        </GlassCard>
      </div>
    </div>
  );
}
