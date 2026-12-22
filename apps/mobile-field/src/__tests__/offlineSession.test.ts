import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import test from 'node:test';
import { compileFunction } from 'node:vm';

// Exercise the actual token cache, refresh queue and HTTP parser with native I/O replaced.
function clientWith(fetch: (url: string) => Promise<Response>) {
  const load = createRequire(import.meta.url);
  const nativeRequire = createRequire(load.resolve('react-native'));
  const { transformFileSync } = load('@babel/core');
  const modules: Record<string, unknown> = {
    'react-native': { Platform: { OS: 'web' } },
    'expo-secure-store': {},
    '@smartcattle/i18n': {
      i18n: { locale: 'vi' },
      matchLocale: () => 'vi',
      acceptLanguage: () => 'vi',
      errorMessage: () => 'Error',
    },
    '@/config': { API_URL: 'https://core.invalid' },
  };
  function run<T>(file: string): T {
    const { code } = transformFileSync(load.resolve(file), {
      configFile: false,
      babelrc: false,
      presets: [load.resolve('babel-preset-expo')],
      caller: { name: 'metro', platform: 'android' },
    });
    const result = {} as T;
    compileFunction(code, ['require', 'exports', 'fetch'])(
      (name: string) => modules[name] ?? nativeRequire(name),
      result,
      fetch,
    );
    return result;
  }
  const auth = run<typeof import('../lib/auth/token-storage.ts')>('../lib/auth/token-storage.ts');
  modules['@/lib/auth/token-storage'] = auth;
  modules['./errors'] = run('../api/errors.ts');
  const client = run<typeof import('../api/client.ts')>('../api/client.ts');
  modules['./client'] = client;
  return { auth, client, tasks: run<typeof import('../api/tasks.api.ts')>('../api/tasks.api.ts') };
}

const progress = { method: 'PATCH' as const, farmId: 'farm', body: { expectedVersion: 5 } };
const path = '/work-tasks/task/progress';

for (const stage of ['request', 'refresh', 'refusal']) {
  test(
    'switching workers during ' + stage + ' cannot replay or sign out the next worker',
    async () => {
      const started = Promise.withResolvers<void>();
      const back = Promise.withResolvers<void>();
      const calls: string[] = [];
      const { auth, client } = clientWith(async (url) => {
        calls.push(url);
        const refresh = url.endsWith('/refresh');
        if (refresh || stage === 'request') {
          started.resolve();
          await back.promise;
        }
        if (refresh && stage !== 'refusal')
          return Response.json({ success: true, data: { token: 'new', refreshToken: 'new-r' } });
        return new Response(null, { status: 401 });
      });
      await auth.setAuthSession('A', 'A-r');
      const request = client.api(path, progress);
      await started.promise;
      await auth.clearAuthSession();
      await auth.setAuthSession('B', 'B-r');
      back.resolve();
      await assert.rejects(request, client.SessionEndedError);
      assert.equal(await auth.getStoredToken(), 'B');
      assert.equal(await auth.getStoredRefreshToken(), 'B-r');
      assert.equal(calls.length, stage === 'request' ? 1 : 2);
    },
  );
}

test('a progress update requires a receipt for the same task and farm', async () => {
  const replies = [
    null,
    { id: 'other', farmId: 'farm' },
    { id: 'task', farmId: 'other' },
    { id: 'task', farmId: 'farm' },
  ];
  const { tasks } = clientWith(async () => Response.json({ data: replies.shift() }));
  const send = () =>
    tasks.updateTaskProgress('farm', 'task', { expectedVersion: 5, progressPercent: 20 }, 'key');
  for (let i = 0; i < 3; i++) await assert.rejects(send(), { status: 0 });
  assert.deepEqual(await send(), { id: 'task', farmId: 'farm' });
});

test('two offline senders share one refresh and each gets its own reply', async () => {
  let refreshes = 0;
  const { auth, client } = clientWith(async (url) => {
    if (url.endsWith('/refresh')) {
      refreshes++;
      return Response.json({ success: true, data: { token: 'new', refreshToken: 'new-r' } });
    }
    return refreshes
      ? Response.json({ data: url.split('/').pop() })
      : new Response(null, { status: 401 });
  });
  await auth.setAuthSession('A', 'A-r');
  assert.deepEqual(await Promise.all([client.api('/one'), client.api('/two')]), ['one', 'two']);
  assert.equal(refreshes, 1);
  assert.equal(await auth.getStoredRefreshToken(), 'new-r');
});
