import { test } from 'node:test';
import assert from 'node:assert/strict';
import * as agent from './index.ts';

test('agent metrics use the chosen locale and never expose unrecognized keys', () => {
  assert.equal(agent.agentFieldLabel?.('estimatedAgeMonths', 'vi'), 'Tuổi ước tính (tháng)');
  assert.equal(agent.agentFieldLabel?.('treatmentCount', 'vi'), 'Số lần điều trị');
  assert.equal(agent.agentFieldLabel?.('initialWeightKg', 'en'), 'Entry weight (kg)');
  assert.equal(agent.agentFieldLabel?.('unknownKey', 'vi'), 'Thông tin khác');
  assert.equal(agent.agentValueLabel?.('IN_PROGRESS', 'vi'), 'Đang thực hiện');
  assert.equal(agent.agentValueLabel?.('Bò Lai Sind', 'vi'), 'Bò Lai Sind');
});
