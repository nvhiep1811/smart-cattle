import { t } from '@lingui/core/macro';
import { ApiError, apiRequest } from '@/api/http';

/** "06:00" of a local business time. */
const hm = (at: string | null | undefined) => (at ? at.slice(11, 16) : '');

/**
 * Why a ticket's Cân & giao bò could not be handed out, in the owner's words: the person already has work at the
 * buyer's time (named, with its hours), their day is not planned yet, the lot has no keeper that day, or else.
 */
export const handOutProblem = async (farmId: string, e: unknown, who: string): Promise<string> => {
  if (!(e instanceof ApiError)) return t`Chưa giao được việc cân. Kiểm tra mạng rồi thử lại.`;
  if (e.code === 'WORK_TASK_TIME_CONFLICT') {
    const id = (e.data as { sources?: { type: string; id: string }[] } | null)?.sources?.find(
      (s) => s.type === 'STANDALONE',
    )?.id;
    if (id) {
      try {
        const clash = await apiRequest<{
          title: string;
          scheduledAt: string;
          dueAt: string | null;
        }>(`/work-tasks/${id}`, { farmId });
        const title = clash.title;
        const from = hm(clash.scheduledAt);
        const to = hm(clash.dueAt);
        return t`${who} đã có việc ${title} ${from}–${to}. Chọn người cân khác hoặc dời giờ tới lấy.`;
      } catch {
        // Named without the work when it cannot be read.
      }
    }
    return t`${who} đã có việc trùng giờ tới lấy. Chọn người cân khác hoặc dời giờ tới lấy.`;
  }
  if (e.code === 'WORK_TASK_TIME_UNVERIFIED')
    return t`Lịch của ${who} hôm đó chưa rõ giờ. Chọn người cân khác.`;
  if (e.status === 400) return t`Lô chưa có người trông hôm đó. Chọn người cân.`;
  if (e.status === 409)
    return t`Chưa giao được: có con còn phân rã thuốc lúc đó, hoặc phiếu đã có việc cân. Tải lại.`;
  return t`Chưa giao được việc cân. Thử lại sau.`;
};

/** The buyer's time already behind us (15 minutes back still counts, as on the server). */
export const pickupPast = (at: string) => new Date(at).getTime() < Date.now() - 15 * 60_000;

/** The first buyer's morning still ahead: today when 06:00 has not passed yet, else tomorrow (yyyy-MM-dd). */
export const firstPickupDay = (today: string) => {
  if (!pickupPast(`${today}T06:00:00`)) return today;
  const d = new Date(`${today}T12:00:00`);
  d.setDate(d.getDate() + 1);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};
