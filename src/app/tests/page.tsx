import type { Metadata } from 'next';
import { TestsHome } from '@/components/tests/TestsHome';

export const metadata: Metadata = {
  title: 'Mock tests',
  description: 'Timed placement-style tests in aptitude, reasoning, verbal ability and core CS, with a debrief from Ora.',
};

export default function TestsPage() {
  return <TestsHome />;
}
