'use client';

import { useEffect, useMemo, useRef, useState } from 'react';
import { Check, Flag, Mic, RotateCcw, Square, Volume2, X } from 'lucide-react';
import { OraAvatar, type OraState } from '@/components/interview/OraAvatar';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Chip, Segmented } from '@/components/ui/Controls';
import { Meter, StatTile } from '@/components/ui/DataViz';
import { GlassCard } from '@/components/ui/Surface';
import { cn } from '@/lib/cn';
import { debriefOf } from '@/lib/engine/mcq';
import { formatDuration, scoreColor } from '@/lib/format';
import { useSettings } from '@/lib/settings';
import { speak, stopSpeaking, type SpeechHandle } from '@/lib/speech/tts';
import type { AssessmentView } from '@/lib/types';

type Filter = 'all' | 'wrong' | 'skipped' | 'flagged';

const LETTERS = ['A', 'B', 'C', 'D', 'E', 'F'];

function PercentRing({ percent, size = 148 }: { percent: number; size?: number }) {
  const stroke = 10;
  const radius = (size - stroke) / 2;
  const circumference = 2 * Math.PI * radius;
  const color = scoreColor(percent / 10);
  return (
    <div className="relative shrink-0" style={{ width: size, height: size }}>
      <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`} className="-rotate-90" aria-hidden>
        <circle cx={size / 2} cy={size / 2} r={radius} fill="none" stroke="rgba(255,255,255,0.08)" strokeWidth={stroke} />
        <circle
          cx={size / 2}
          cy={size / 2}
          r={radius}
          fill="none"
          stroke={color}
          strokeWidth={stroke}
          strokeLinecap="round"
          strokeDasharray={circumference}
          strokeDashoffset={circumference * (1 - Math.max(0, Math.min(100, percent)) / 100)}
          style={{ filter: `drop-shadow(0 0 10px ${color}66)`, transition: 'stroke-dashoffset 1s ease-out' }}
        />
      </svg>
      <div className="absolute inset-0 flex flex-col items-center justify-center">
        <span className="font-mono text-4xl font-semibold tabular-nums text-fg">
          {percent}
          <span className="text-lg text-subtle">%</span>
        </span>
      </div>
    </div>
  );
}

export function TestResult({ view }: { view: AssessmentView }) {
  const result = view.result!;
  const { settings } = useSettings();
  const [filter, setFilter] = useState<Filter>('all');
  const [oraState, setOraState] = useState<OraState>('idle');
  const speechRef = useRef<SpeechHandle | null>(null);

  const debrief = useMemo(() => debriefOf(result), [result]);
  const reviewByPosition = useMemo(
    () => new Map(result.review.map(item => [item.position, item])),
    [result.review],
  );

  useEffect(
    () => () => {
      speechRef.current?.cancel();
      stopSpeaking();
    },
    [],
  );

  const toggleDebrief = async () => {
    if (oraState === 'speaking') {
      speechRef.current?.cancel();
      stopSpeaking();
      setOraState('idle');
      return;
    }
    setOraState('speaking');
    const handle = speak(debrief, {
      voiceURI: settings.voiceURI,
      rate: settings.speechRate,
      lang: settings.recognitionLang,
    });
    speechRef.current = handle;
    await handle.done;
    setOraState('idle');
  };

  const counts = {
    all: view.questions.length,
    wrong: result.review.filter(item => item.chosenIndex != null && !item.correct).length,
    skipped: result.review.filter(item => item.chosenIndex == null).length,
    flagged: result.review.filter(item => item.flagged).length,
  };
  const shown = view.questions.filter(question => {
    const item = reviewByPosition.get(question.position);
    if (!item) return false;
    if (filter === 'wrong') return item.chosenIndex != null && !item.correct;
    if (filter === 'skipped') return item.chosenIndex == null;
    if (filter === 'flagged') return item.flagged;
    return true;
  });

  const retakeHref = '/tests';
  // Only a technical weak spot makes sense as the focus of a spoken interview with Ora.
  const weakTopic =
    result.weakTopics.find(topic =>
      view.questions.some(question => question.topic === topic && question.section === 'technical'),
    ) ??
    view.questions.find(
      question => question.section === 'technical' && !reviewByPosition.get(question.position)?.correct,
    )?.topic;
  const practiseHref = weakTopic ? `/start?track=technical&topic=${encodeURIComponent(weakTopic)}` : '/start';

  return (
    <div className="mx-auto max-w-5xl space-y-6">
      <GlassCard strong className="p-6 sm:p-8">
        <div className="flex flex-col items-center gap-6 sm:flex-row sm:items-start">
          <PercentRing percent={result.percent} />
          <div className="min-w-0 flex-1 text-center sm:text-left">
            <p className="text-xs font-semibold uppercase tracking-[0.18em] text-mint/80">Mock test result</p>
            <h1 className="mt-1 text-2xl font-semibold tracking-tight text-fg sm:text-3xl">{result.band}</h1>
            <p className="mt-2 text-sm text-muted">
              {view.sections.map(section => section.label).join(' · ')} · {result.score} of {result.maxScore} marks
              {view.negativeMarking && ' with negative marking'}
              {result.timedOut && ' · submitted when time ran out'}
            </p>
            <div className="mt-4 flex flex-wrap justify-center gap-2 sm:justify-start">
              <ButtonLink href={retakeHref} variant="primary" size="sm">
                <RotateCcw className="size-4" /> Take another test
              </ButtonLink>
              <ButtonLink href={practiseHref} variant="glass" size="sm">
                <Mic className="size-4" /> {weakTopic ? `Practise ${weakTopic} out loud with Ora` : 'Practise an interview with Ora'}
              </ButtonLink>
            </div>
          </div>
        </div>

        <div className="mt-6 grid grid-cols-2 gap-3 sm:grid-cols-4">
          <StatTile label="Correct" value={result.correct} hint={`of ${result.maxScore}`} />
          <StatTile label="Wrong" value={result.wrong} hint={view.negativeMarking ? `−${result.wrong * 0.25} marks` : 'no penalty'} />
          <StatTile label="Accuracy" value={`${result.accuracy}%`} hint="of attempted" />
          <StatTile
            label="Time"
            value={formatDuration(result.timeTakenSeconds)}
            hint={`of ${formatDuration(view.durationSeconds)}`}
          />
        </div>
      </GlassCard>

      <div className="grid gap-6 lg:grid-cols-[1fr_1fr]">
        <GlassCard className="p-6">
          <div className="flex items-start gap-4">
            <OraAvatar persona="mentor" state={oraState} size={84} showRing={false} />
            <div className="min-w-0 flex-1">
              <div className="flex items-center justify-between gap-2">
                <h2 className="text-sm font-semibold text-fg">Ora&apos;s debrief</h2>
                {settings.voiceEnabled && (
                  <Button variant="ghost" size="sm" onClick={() => void toggleDebrief()}>
                    {oraState === 'speaking' ? <Square className="size-3.5" /> : <Volume2 className="size-3.5" />}
                    {oraState === 'speaking' ? 'Stop' : 'Listen'}
                  </Button>
                )}
              </div>
              <p className="mt-2 text-sm leading-relaxed text-muted">{debrief}</p>
              {result.weakTopics.length > 0 && (
                <div className="mt-3 flex flex-wrap gap-2">
                  {result.weakTopics.map(topic => (
                    <Chip key={topic} tone="amber">
                      {topic}
                    </Chip>
                  ))}
                </div>
              )}
              <p className="mt-3 text-[0.7rem] text-subtle">
                Ora is an AI coach. This debrief is generated from your marks, not a hiring decision.
              </p>
            </div>
          </div>
        </GlassCard>

        <GlassCard className="p-6">
          <h2 className="text-sm font-semibold text-fg">Sections</h2>
          <div className="mt-4 space-y-4">
            {result.sections.map(section => (
              <Meter
                key={section.id}
                value={Math.max(0, section.score)}
                max={section.total}
                label={section.label}
                hint={`${section.correct} right · ${section.wrong} wrong · ${section.skipped} blank · ${section.accuracy}% accuracy`}
              />
            ))}
          </div>
        </GlassCard>
      </div>

      <GlassCard className="p-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-sm font-semibold text-fg">Answer review</h2>
          <Segmented
            size="sm"
            className="w-auto"
            ariaLabel="Filter questions"
            options={[
              { value: 'all', label: `All ${counts.all}` },
              { value: 'wrong', label: `Wrong ${counts.wrong}` },
              { value: 'skipped', label: `Blank ${counts.skipped}` },
              { value: 'flagged', label: `Flagged ${counts.flagged}` },
            ]}
            value={filter}
            onChange={setFilter}
          />
        </div>

        <ol className="mt-5 space-y-4">
          {shown.map(question => {
            const item = reviewByPosition.get(question.position)!;
            return (
              <li key={question.position} className="rounded-2xl border border-white/8 bg-white/[0.02] p-4">
                <div className="flex flex-wrap items-center gap-2 text-xs">
                  <span className="font-mono text-subtle">Q{question.position}</span>
                  <Chip tone={item.correct ? 'mint' : item.chosenIndex == null ? 'neutral' : 'rose'}>
                    {item.correct ? 'Correct' : item.chosenIndex == null ? 'Left blank' : 'Wrong'}
                  </Chip>
                  <Chip>{question.topic}</Chip>
                  {item.flagged && (
                    <Chip tone="amber">
                      <Flag className="size-3" /> Flagged
                    </Chip>
                  )}
                  {item.timeSpentSeconds > 0 && (
                    <span className="text-subtle">{formatDuration(item.timeSpentSeconds)}</span>
                  )}
                </div>
                <p className="mt-3 whitespace-pre-line text-sm leading-relaxed text-fg">{question.prompt}</p>
                <ul className="mt-3 grid gap-2 sm:grid-cols-2">
                  {question.options.map((option, index) => {
                    const isAnswer = index === item.answerIndex;
                    const isChosen = index === item.chosenIndex;
                    return (
                      <li
                        key={index}
                        className={cn(
                          'flex items-center gap-3 rounded-xl border px-3 py-2 text-sm',
                          isAnswer
                            ? 'border-mint/50 bg-mint/10 text-fg'
                            : isChosen
                              ? 'border-rose/50 bg-rose/10 text-fg'
                              : 'border-white/8 text-muted',
                        )}
                      >
                        <span className="font-mono text-xs text-subtle">{LETTERS[index]}</span>
                        <span className="min-w-0 flex-1">{option}</span>
                        {isAnswer && <Check className="size-4 text-mint" aria-label="Correct answer" />}
                        {isChosen && !isAnswer && <X className="size-4 text-rose" aria-label="Your answer" />}
                      </li>
                    );
                  })}
                </ul>
                {item.explanation && (
                  <p className="mt-3 text-xs leading-relaxed text-muted">
                    <span className="font-semibold text-fg">Why: </span>
                    {item.explanation}
                  </p>
                )}
              </li>
            );
          })}
          {shown.length === 0 && <p className="py-6 text-center text-sm text-muted">Nothing to show here.</p>}
        </ol>
      </GlassCard>
    </div>
  );
}
