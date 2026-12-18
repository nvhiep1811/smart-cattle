import { useEffect, useRef, useState } from 'react';
import { turnReference } from './agentResult';

type Sample = {
  mode: 'act' | 'ask';
  start: number;
  waiting?: number;
  reference: Promise<string>;
};

// Record commit-to-screen phases, not network time alone. Never include prompts or credentials.
export function useAgentTiming(busy: boolean, failed: boolean, draftKey: string) {
  const current = useRef<Sample | null>(null);
  const latestReference = useRef<Promise<string> | null>(null);
  const [reference, setReference] = useState('');
  useEffect(() => {
    const sample = current.current;
    if (!sample) return;
    if (busy) {
      sample.waiting ??= performance.now();
      return;
    }
    current.current = null;
    const end = performance.now();
    void sample.reference.then((id) => {
      const detail = { mode: sample.mode, reference: id, failed };
      if (sample.waiting)
        performance.measure('agent.waiting', { start: sample.start, end: sample.waiting, detail });
      performance.measure('agent.result', { start: sample.start, end, detail });
    });
  }, [busy, failed, draftKey]);
  useEffect(
    () => () => {
      current.current = null;
      latestReference.current = null;
    },
    [],
  );
  return {
    reference,
    start(mode: 'act' | 'ask', key: string) {
      const id = turnReference(key).catch(() => '');
      // A fast error can finish the timing sample before the digest is ready.
      latestReference.current = id;
      current.current = { start: performance.now(), mode, reference: id };
      setReference('');
      void id.then((value) => {
        if (latestReference.current === id) setReference(value);
      });
    },
  };
}
