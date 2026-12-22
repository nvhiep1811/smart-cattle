import { bindStepPhotos, handInTask } from '@/api/acceptance.api';
import { addWeighIn } from '@/api/cattle.api';
import { ApiError, SessionEndedError, api } from '@/api/client';
import { bindReportPhotos, reportHealth, type HealthReport } from '@/api/health.api';
import { sendReadings, type ReadingsBody } from '@/api/readings.api';
import type { Photo } from '@/api/scan.api';
import { uploadHealthPhoto, uploadStepPhoto } from '@/features/evidence';
import { flushOutbox, outbox, type OutboxItem } from '@/sync';
import { keepObservationPhotos, releaseObservationPhotos } from './reportPhotos';
import { routeObservation } from './routeObservation';

type Receipt = NonNullable<NonNullable<OutboxItem['observation']>['receipt']>;
type Input = {
  farmId: string;
  userId: string;
  key: string;
  label: string;
  body: HealthReport | ReadingsBody;
  readings?: { observedAt: string; proof: boolean };
  weightKg: number | null;
  shots: Photo[];
};

export async function queueObservation(input: Input) {
  const { farmId, userId, body, key, label, weightKg, readings, shots } = input;
  const worker = outbox.forWorker(userId, farmId);
  if (!worker.isCurrent()) throw new SessionEndedError();
  const cowPhoto = await keepObservationPhotos(body.cattleId, shots);
  let receipt: Receipt | undefined;
  const stop = outbox.subscribe(() => {
    const row = outbox.items(farmId).find((i) => i.id === key);
    if (row?.observation?.receipt) receipt = row.observation.receipt;
  });
  try {
    try {
      if (!worker.isCurrent()) throw new SessionEndedError();
      await outbox.add({
        owner: worker.owner,
        farmId,
        id: key,
        label,
        kind: 'health-report',
        cowPhoto,
        observation: { weightKg, readings },
        request: {
          path: readings ? '/work-tasks/readings' : '/health-records',
          method: 'POST',
          body,
        },
      });
    } catch (error) {
      releaseObservationPhotos(cowPhoto);
      throw error;
    }
    // Delivery failures remain visible on the durable queue.
    await flushOutbox().catch(() => undefined);
    const row = outbox.items(farmId).find((i) => i.id === key);
    return { receipt, state: row?.state, error: row?.error, photoCount: shots.length };
  } finally {
    stop();
  }
}

function asObservation(body: ReadingsBody, observedAt: string): HealthReport {
  return {
    cattleId: body.cattleId,
    observedAt,
    symptoms:
      [...body.signs, ...body.otherSigns].join(', ') || (body.healthy ? 'Khoẻ' : 'Đo thông số'),
    temperature: body.temperature,
    signs: body.signs,
    note: body.note,
    followUp: [body.choice, body.reason].filter(Boolean).join(': ') || null,
    separation: body.separation,
  };
}

export async function deliverObservation(item: OutboxItem, isCurrent: () => boolean) {
  const { farmId, id: key, observation, cowPhoto } = item;
  if (!observation || !cowPhoto) throw new ApiError(400, 'INVALID_INPUT', 'Incomplete report');
  const { weightKg, readings } = observation;
  const body = item.request.body as ReadingsBody;
  const health = readings
    ? asObservation(body, readings.observedAt)
    : (item.request.body as HealthReport);
  const check = () => {
    if (!isCurrent()) throw new SessionEndedError();
  };
  let receipt = observation.receipt;
  if (!receipt) {
    const result = await routeObservation(
      async () =>
        readings
          ? { id: (await sendReadings(farmId, body, key))?.workTaskId }
          : reportHealth(farmId, health, key),
      () => {
        check();
        return api<{ id: string }>('/late-health-reports', {
          method: 'POST',
          farmId,
          body: { observation: health, weightKg, photoCount: cowPhoto.photos.length },
          headers: { 'Idempotency-Key': key },
        });
      },
      (e) => (e instanceof ApiError ? e.status : 0),
    );
    if (!result.value?.id) throw new Error('Missing report receipt');
    receipt = { kind: result.kind, id: result.value.id };
    check();
    await outbox.recordHealthReceipt(key, receipt);
  }
  check();
  const late = receipt.kind === 'late';
  if (!late && !readings && weightKg != null) {
    const weight = await addWeighIn(
      farmId,
      health.cattleId,
      { measuredAt: health.observedAt, weightKg },
      key + ':weight',
    );
    if (!weight?.id) throw new Error('Missing weigh-in receipt');
  }
  const task = !late && readings;
  if (task && !readings.proof) return;
  const photos = task ? cowPhoto.photos.slice(-1) : cowPhoto.photos;
  const ids: string[] = [];
  for (const p of photos) {
    check();
    const shot = { uri: p.localUri, width: p.width, height: p.height };
    const checkpoint = {
      isCurrent,
      scanId: p.scanId,
      onUploaded: (id: string) => outbox.markPhotoScanning(key, p.localUri, id),
    };
    const id =
      p.attachmentId ??
      (task
        ? await uploadStepPhoto(farmId, receipt.id, shot, checkpoint)
        : await uploadHealthPhoto(farmId, receipt.id, shot, late, checkpoint));
    check();
    if (!p.attachmentId) await outbox.updateCowPhotoAttachment(key, p.localUri, id);
    ids.push(id);
  }
  if (task) {
    check();
    await bindStepPhotos(farmId, receipt.id, 1, ids, key + ':proof');
    check();
    await handInTask(farmId, receipt.id, key + ':hand-in', null);
    return;
  }
  for (let i = 0; i < ids.length; i += 5) {
    check();
    const batch = ids.slice(i, i + 5);
    const files = await bindReportPhotos(farmId, receipt.id, batch, late);
    if (!batch.every((id) => files?.some((file) => file.id === id)))
      throw new Error('Missing photo receipt');
  }
}
