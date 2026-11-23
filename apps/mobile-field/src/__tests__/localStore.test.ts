import { test } from 'node:test';
import assert from 'node:assert/strict';
import { localStore } from '../sync/snapshot/localStore.ts';
import type { SnapshotItem } from '../sync/snapshot/api.ts';

test('localStore staging and atomic commit preserves data integrity', async () => {
  const farmId = 'farm_test_001';
  await localStore.init(farmId);
  await localStore.clear();

  // Create staging session
  const staging = localStore.createStagingSession();

  const mockCows: SnapshotItem[] = [
    {
      entityType: 'CATTLE',
      entityId: 'cow_1',
      data: { id: 'cow_1', code: 'VN-001', breed: 'Brahman', status: 'ACTIVE', barnId: 'barn_1' },
    },
    {
      entityType: 'CATTLE',
      entityId: 'cow_2',
      data: { id: 'cow_2', code: 'VN-002', breed: 'Angus', status: 'ACTIVE', barnId: 'barn_2' },
    },
  ];

  const mockTasks: SnapshotItem[] = [
    {
      entityType: 'WORK_TASK',
      entityId: 'task_1',
      data: {
        id: 'task_1',
        title: 'Cho ăn sáng',
        scheduledAt: new Date().toISOString().slice(0, 10) + 'T07:00:00Z',
        status: 'PENDING',
      },
    },
  ];

  // Put into staging
  staging.putBatch([...mockCows, ...mockTasks]);

  // Before commit, active store should still be empty
  assert.equal(localStore.getEntities('CATTLE').length, 0);

  // Commit atomically
  await staging.commit();

  // After commit, data should be in active store
  const cattle = localStore.getEntities('CATTLE');
  assert.equal(cattle.length, 2);

  const cow1 = localStore.getEntity('CATTLE', 'cow_1');
  assert.equal(cow1?.code, 'VN-001');

  // Test search query
  const searchResults = localStore.listCattle('002');
  assert.equal(searchResults.length, 1);
  assert.equal(searchResults[0].code, 'VN-002');

  // Test today tasks
  const todayTasks = localStore.listTasksToday();
  assert.equal(todayTasks.length, 1);
  assert.equal(todayTasks[0].title, 'Cho ăn sáng');

  // Clean up
  await localStore.clear();
  assert.equal(localStore.getEntities('CATTLE').length, 0);
});
