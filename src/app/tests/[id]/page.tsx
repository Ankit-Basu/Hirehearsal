import type { Metadata } from 'next';
import { TestRunner } from '@/components/tests/TestRunner';

export const metadata: Metadata = {
  title: 'Mock test',
  robots: { index: false },
};

export default async function TestPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <TestRunner id={id} />;
}
