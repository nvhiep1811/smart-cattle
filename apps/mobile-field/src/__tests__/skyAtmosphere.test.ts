import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MASTER_ARC_P0,
  MASTER_ARC_P1,
  MASTER_ARC_P2,
  MASTER_ARC_P3,
  MASTER_ARC_SVG_PATH,
  calculateEveningShiftProgress,
  calculateMorningShiftProgress,
  calculateSkyAtmosphere,
  getShiftTimePeriod,
  mapTaskTimeToArc,
  minutesToTimeString,
  splitBezier,
  timeStringToMinutes,
} from '../features/tasks/utils/skyAtmosphere.ts';

test('timeStringToMinutes and minutesToTimeString convert back and forth', () => {
  assert.equal(timeStringToMinutes('06:00'), 360);
  assert.equal(timeStringToMinutes('09:40'), 580);
  assert.equal(timeStringToMinutes('12:00'), 720);
  assert.equal(timeStringToMinutes('18:00'), 1080);
  assert.equal(timeStringToMinutes('23:59'), 1439);

  assert.equal(minutesToTimeString(360), '06:00');
  assert.equal(minutesToTimeString(580), '09:40');
  assert.equal(minutesToTimeString(720), '12:00');
  assert.equal(minutesToTimeString(1080), '18:00');
});

test('getShiftTimePeriod partitions 24h into 3 continuous natural periods', () => {
  // Period 1: 00:00 - 05:59 (12h đêm tới 6h sáng) -> dawn_new_day
  assert.equal(getShiftTimePeriod(0), 'dawn_new_day'); // 00:00
  assert.equal(getShiftTimePeriod(120), 'dawn_new_day'); // 02:00
  assert.equal(getShiftTimePeriod(270), 'dawn_new_day'); // 04:30
  assert.equal(getShiftTimePeriod(359), 'dawn_new_day'); // 05:59

  // Period 2: 06:00 - 17:59 (6h sáng tới 6h chiều) -> day_shift
  assert.equal(getShiftTimePeriod(360), 'day_shift'); // 06:00
  assert.equal(getShiftTimePeriod(580), 'day_shift'); // 09:40
  assert.equal(getShiftTimePeriod(720), 'day_shift'); // 12:00
  assert.equal(getShiftTimePeriod(1079), 'day_shift'); // 17:59

  // Period 3: 18:00 - 23:59 (6h chiều tới 12h đêm) -> night_shift_evening
  assert.equal(getShiftTimePeriod(1080), 'night_shift_evening'); // 18:00
  assert.equal(getShiftTimePeriod(1353), 'night_shift_evening'); // 22:33
  assert.equal(getShiftTimePeriod(1439), 'night_shift_evening'); // 23:59
});

test('calculateMorningShiftProgress (Vòm 1: 00:00 - 12:00) handles dawn moon and daytime sun correctly', () => {
  // 1. Dawn at 02:30 (150 minutes): Moon is active on dawn/night sky
  const dawnProg = calculateMorningShiftProgress(150);
  assert.equal(dawnProg.timeStr, '02:30');
  assert.equal(dawnProg.status, 'in_progress');
  assert.equal(dawnProg.celestialType, 'moon');
  assert.equal(dawnProg.showCelestial, true);
  assert.equal(dawnProg.bgPeriod, 'dawn');
  assert(Math.abs(dawnProg.t - 150 / 720) < 0.01);

  // 2. Daytime at 08:30 (510 minutes): Sun is active on daylight sky
  const liveDayProg = calculateMorningShiftProgress(510);
  assert.equal(liveDayProg.timeStr, '08:30');
  assert.equal(liveDayProg.status, 'in_progress');
  assert.equal(liveDayProg.celestialType, 'sun');
  assert.equal(liveDayProg.showCelestial, true);
  assert.equal(liveDayProg.bgPeriod, 'day');
  assert(Math.abs(liveDayProg.t - 510 / 720) < 0.01);

  // 3. Afternoon at 15:00 (900 minutes): Morning shift has completed at 12:00 (celestial moved to evening arc)
  const completedProg = calculateMorningShiftProgress(900);
  assert.equal(completedProg.timeStr, '12:00');
  assert.equal(completedProg.t, 1.0);
  assert.equal(completedProg.status, 'completed');
  assert.equal(completedProg.showCelestial, false);
});

test('calculateEveningShiftProgress (Vòm 2: 12:00 - 24:00) prevents bug where celestial sat parked at 12:00 or 18:00 in morning', () => {
  // 1. Morning user scenario at 08:26 (506 minutes):
  // Swiping to evening shift must show upcoming at 12:00, showCelestial MUST be FALSE (no parked Sun)!
  const morningPreview = calculateEveningShiftProgress(506);
  assert.equal(morningPreview.timeStr, '12:00');
  assert.equal(morningPreview.t, 0.0);
  assert.equal(morningPreview.status, 'upcoming');
  assert.equal(morningPreview.showCelestial, false);
  assert.equal(morningPreview.bgPeriod, 'day');
  assert.notEqual(morningPreview.timeStr, '18:00', 'Must not show 18:00 when time is morning!');

  // 2. Afternoon at 15:00 (900 minutes): Sun descending towards sunset
  const afternoonProg = calculateEveningShiftProgress(900);
  assert.equal(afternoonProg.timeStr, '15:00');
  assert.equal(afternoonProg.status, 'in_progress');
  assert.equal(afternoonProg.celestialType, 'sun');
  assert.equal(afternoonProg.showCelestial, true);
  assert.equal(afternoonProg.bgPeriod, 'day');
  assert(Math.abs(afternoonProg.t - 180 / 720) < 0.01); // 0.25

  // 3. Night at 21:00 (1260 minutes): Moon active on starry night sky
  const nightProg = calculateEveningShiftProgress(1260);
  assert.equal(nightProg.timeStr, '21:00');
  assert.equal(nightProg.status, 'in_progress');
  assert.equal(nightProg.celestialType, 'moon');
  assert.equal(nightProg.showCelestial, true);
  assert.equal(nightProg.bgPeriod, 'night');
  assert(Math.abs(nightProg.t - 540 / 720) < 0.01); // 0.75
});

test('mapTaskTimeToArc maps tasks accurately to Morning (0-12h) or Evening (12-24h) arcs', () => {
  const morningTask = mapTaskTimeToArc('09:00');
  assert.equal(morningTask.shift, 'MORNING');
  assert.equal(morningTask.t, 0.75); // 540 / 720

  const afternoonTask = mapTaskTimeToArc('15:00');
  assert.equal(afternoonTask.shift, 'EVENING');
  assert.equal(afternoonTask.t, 0.25); // 180 / 720

  const nightTask = mapTaskTimeToArc('21:00');
  assert.equal(nightTask.shift, 'EVENING');
  assert.equal(nightTask.t, 0.75); // 540 / 720
});

test('MASTER_ARC_SVG_PATH is valid SVG cubic bezier command', () => {
  assert(MASTER_ARC_SVG_PATH.startsWith('M 14.0,194.0 C'));
  assert(MASTER_ARC_SVG_PATH.endsWith('356.0,194.0'));
});

test('calculateSkyAtmosphere correctly returns daytime properties at 09:40', () => {
  const sky = calculateSkyAtmosphere(580); // 09:40
  assert.equal(sky.phase, 'day');
  assert.equal(sky.nightOpacity, 0);
  assert.equal(sky.celestial.type, 'sun');
  assert.equal(sky.isNight, false);
  assert.equal(sky.gaugeTheme.numberColor, '#1e293b');
  assert(Math.abs(sky.tArc - 0.306) < 0.01);
});

test('calculateSkyAtmosphere transitions to golden hour at 16:30', () => {
  const sky = calculateSkyAtmosphere(990); // 16:30
  assert.equal(sky.phase, 'golden_hour');
  assert(sky.nightOpacity > 0 && sky.nightOpacity < 0.25);
  assert(sky.twilightTint.opacity > 0);
  assert.equal(sky.celestial.type, 'sun');
});

test('calculateSkyAtmosphere transitions to sunset and dusk around 17:45 - 18:35', () => {
  const sunset = calculateSkyAtmosphere(1065); // 17:45
  assert.equal(sunset.phase, 'sunset');
  assert(sunset.nightOpacity >= 0.25 && sunset.nightOpacity <= 0.85);
  assert(sunset.twilightTint.opacity > 0);

  const dusk = calculateSkyAtmosphere(1115); // 18:35
  assert.equal(dusk.phase, 'sunset');
  assert(dusk.nightOpacity > 0.65);
  assert.equal(dusk.celestial.type, 'moon');
});

test('calculateSkyAtmosphere turns into full night sky at 21:00', () => {
  const night = calculateSkyAtmosphere(1260); // 21:00
  assert.equal(night.phase, 'night');
  assert.equal(night.nightOpacity, 1.0);
  assert.equal(night.celestial.type, 'moon');
  assert.equal(night.isNight, true);
  assert.equal(night.gaugeTheme.numberColor, '#f8fafc');
});

test('splitBezier maintains C1 and C2 continuity at split point', () => {
  const split = splitBezier(MASTER_ARC_P0, MASTER_ARC_P1, MASTER_ARC_P2, MASTER_ARC_P3, 0.32);
  assert.equal(split.left[3].x, split.point.x);
  assert.equal(split.left[3].y, split.point.y);
  assert.equal(split.right[0].x, split.point.x);
  assert.equal(split.right[0].y, split.point.y);

  // Split point near sun coordinates on widened dome
  assert(Math.abs(split.point.x - 108.4) < 1.0);
  assert(Math.abs(split.point.y - 75.2) < 1.0);
});

test('a task right after noon gets a visible "next" dot on the evening arc, not on the morning one', async () => {
  const { arcDotsOf } = await import('../features/tasks/utils/skyAtmosphere.ts');
  const items = [{ id: 'a', timeStr: '12:15', isCompleted: false }];
  const now = calculateEveningShiftProgress(0, '12:10').t;

  assert.deepEqual(arcDotsOf(items, 'morning', 1), []);
  const [dot] = arcDotsOf(items, 'evening', now);
  assert.equal(dot.state, 'next');
  assert.ok(dot.t > now, 'the dot sits ahead of the sun');
  assert.ok(dot.t < 0.06, 'and close to 12:15, not pushed far along the arc');
});

test('arc dots tell done, late and grouped work apart', async () => {
  const { arcDotsOf } = await import('../features/tasks/utils/skyAtmosphere.ts');
  const dots = arcDotsOf(
    [
      { id: 'done', timeStr: '07:00', isCompleted: true },
      { id: 'late', timeStr: '08:00', isCompleted: false },
      { id: 'group', timeStr: '10:00', isCompleted: false, badgeCount: 3 },
    ],
    'morning',
    calculateMorningShiftProgress(0, '09:00').t,
  );
  assert.deepEqual(
    dots.map((d) => [d.id, d.state, d.count]),
    [
      ['done', 'done', undefined],
      ['late', 'late', undefined],
      ['group', 'group', 3],
    ],
  );
});

test('handed-in work waits on the arc and returned work needs the worker again', async () => {
  const { arcDotsOf } = await import('../features/tasks/utils/skyAtmosphere.ts');
  const dots = arcDotsOf(
    [
      { id: 'waiting', timeStr: '07:00', isCompleted: false, review: 'SUBMITTED' as const },
      { id: 'back', timeStr: '11:00', isCompleted: false, review: 'RETURNED' as const },
    ],
    'morning',
    calculateMorningShiftProgress(0, '09:00').t,
  );
  // Past its time but handed in: not late. Still ahead of the sun but returned: it needs doing now.
  assert.deepEqual(
    dots.map((d) => [d.id, d.state]),
    [
      ['waiting', 'waiting'],
      ['back', 'late'],
    ],
  );
});
