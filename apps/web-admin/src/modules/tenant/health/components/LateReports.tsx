import { useLingui } from '@lingui/react/macro';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { components } from '@/api/generated/core';
import { apiRequest, newIdempotencyKey } from '@/api/http';
import { Dialog } from '@/components/ui/Dialog';
import type { StepPhotos } from '@/api/tenant/taskAcceptance';
import { StepPhotoStrip } from '@/modules/tenant/approvals/components/StepPhotoStrip';
import { SEVERITY } from '../healthLabels';

type Report = components['schemas']['LateReport'];
const path = '/late-health-reports';

function LatePhotos({ farmId, report }: { farmId: string; report: Report }) {
  const { t } = useLingui();
  const expected = report.report.photoCount;
  const photos = useQuery({
    queryKey: ['tenant', 'late-health-reports', farmId, 'photos', report.id],
    queryFn: () => apiRequest<StepPhotos['files']>(`${path}/${report.id}/photos`, { farmId }),
    refetchInterval: (query) =>
      !query.state.error && expected && (query.state.data?.length ?? 0) < expected ? 15000 : false,
  });
  if (photos.isError)
    return (
      <button
        type="button"
        onClick={() => void photos.refetch()}
      >{t`Không tải được ảnh. Thử lại`}</button>
    );
  if (photos.isPending) return <p role="status">{t`Đang tải…`}</p>;
  const count = photos.data.length;
  return (
    <>
      {expected != null && count < expected && (
        <p role="status">{t`Đã nhận ${count}/${expected} ảnh`}</p>
      )}
      <StepPhotoStrip files={photos.data} />
    </>
  );
}

export function LateReports({ farmId }: { farmId: string }) {
  const { t, i18n } = useLingui();
  const [open, setOpen] = useState(false);
  const [reviewed, setReviewed] = useState(false);
  const [page, setPage] = useState(0);
  const client = useQueryClient();
  const scope = ['tenant', 'late-health-reports', farmId] as const;
  const reportPage = (pageIndex: number) => ({
    queryKey: [...scope, reviewed, pageIndex],
    queryFn: () =>
      apiRequest<Report[]>(path, {
        farmId,
        query: { reviewed: String(reviewed), page: pageIndex },
      }),
  });
  const reports = useQuery({
    ...reportPage(page),
    refetchInterval: open ? false : 60000,
    staleTime: 0,
  });
  // Core returns up to 20 rows and no total. Look ahead only while the dialog is open.
  const fullPage = reports.data?.length === 20;
  const next = useQuery({
    ...reportPage(page + 1),
    enabled: open && fullPage,
    retry: false,
    staleTime: 0,
  });
  const submit = useMutation({
    mutationFn: ({ id, note }: { id: string; note: string }) =>
      apiRequest<{ id: string }>(`${path}/${id}/review`, {
        method: 'POST',
        farmId,
        body: { note },
        idempotencyKey: newIdempotencyKey(),
      }),
    onSuccess: () => {
      if (!reviewed && page > 0 && reports.data?.length === 1) setPage(page - 1);
    },
    onSettled: () => client.invalidateQueries({ queryKey: scope }),
  });
  const label = t`Báo cáo sau bán`;
  return (
    <>
      <button
        type="button"
        className="shrink-0 rounded-lg border border-line px-3 py-2 text-sm font-semibold text-ink"
        onClick={() => {
          setOpen(true);
          void reports.refetch();
        }}
      >
        {label}
        {reports.error ? ' !' : !reviewed && reports.data?.length ? ' •' : ''}
      </button>
      {open && (
        <Dialog
          title={label}
          size="lg"
          onClose={() => {
            setOpen(false);
            setPage(0);
            setReviewed(false);
          }}
        >
          <p className="mb-3 text-sm text-ink">{t`Chỉ lưu để đối chiếu. Bò vẫn ở trạng thái đã bán, sổ bệnh và giao dịch không thay đổi.`}</p>
          <div className="mb-4 flex flex-wrap gap-4">
            {[false, true].map((value) => (
              <button
                type="button"
                key={String(value)}
                aria-pressed={value === reviewed}
                className="py-2 aria-pressed:font-bold aria-pressed:underline"
                onClick={() => {
                  setReviewed(value);
                  setPage(0);
                }}
              >
                {value ? t`Đã đối chiếu` : t`Chờ đối chiếu`}
              </button>
            ))}
            <button
              type="button"
              onClick={() => {
                void reports.refetch();
                if (fullPage) void next.refetch();
              }}
            >{t`Làm mới`}</button>
          </div>
          {reports.isError ? (
            <p role="alert">{t`Không tải được báo cáo. Hãy thử lại.`}</p>
          ) : reports.isPending ? (
            <p role="status">{t`Đang tải…`}</p>
          ) : !reports.data.length ? (
            <p>{t`Không có báo cáo trên trang này.`}</p>
          ) : (
            reports.data.map((r) => {
              const o = r.report.observation;
              return (
                <article
                  key={r.id}
                  className="border-t border-line py-4 text-sm [overflow-wrap:anywhere]"
                >
                  <h3 className="text-base font-semibold">
                    {r.cattleCode} · {r.reporterName || r.reporterId}
                  </h3>
                  <p>
                    {t`Quan sát`}: {o.observedAt.replace('T', ' ')} · {t`Đã bán`}:{' '}
                    {r.soldAt.replace('T', ' ')}
                  </p>
                  <p>
                    {t`Tiếp nhận`}:{' '}
                    {new Date(r.receivedAt).toLocaleString(i18n.locale, {
                      timeZone: 'Asia/Ho_Chi_Minh',
                    })}
                  </p>
                  <p>
                    {t`Giao dịch bán`}: {r.saleId}
                  </p>
                  <p>
                    {t`Mã phiếu`}: {r.id}
                  </p>
                  {r.report.photoCount !== 0 && <LatePhotos farmId={farmId} report={r} />}
                  <p className="my-2 whitespace-pre-wrap font-medium">{o.symptoms}</p>
                  <p>
                    {[
                      o.temperature != null && o.temperature + ' °C',
                      r.report.weightKg != null && r.report.weightKg + ' kg',
                      o.signs?.join(', '),
                      o.severity && (SEVERITY[o.severity]?.label ?? o.severity),
                      o.followUp,
                      o.note !== o.symptoms && o.note,
                      o.separation?.mode === 'IN_PLACE' && t`Tách tại chỗ`,
                      o.separation?.mode === 'MOVED' && t`Chuyển chuồng`,
                      o.separation?.toBarnId,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </p>
                  {reviewed ? (
                    <p className="mt-2 whitespace-pre-wrap">
                      {t`Kết quả đối chiếu`}: {r.reviewNote} ·{' '}
                      {r.reviewedAt &&
                        new Date(r.reviewedAt).toLocaleString(i18n.locale, {
                          timeZone: 'Asia/Ho_Chi_Minh',
                        })}
                    </p>
                  ) : (
                    <form
                      className="mt-3 grid gap-2"
                      onSubmit={(e) => {
                        e.preventDefault();
                        const note = String(new FormData(e.currentTarget).get('note') ?? '').trim();
                        if (note && !submit.isPending) submit.mutate({ id: r.id, note });
                      }}
                    >
                      <label>
                        {t`Kết quả đối chiếu`}
                        <textarea
                          name="note"
                          required
                          maxLength={1000}
                          className="mt-1 block w-full rounded-lg border border-line bg-ground p-2"
                        />
                      </label>
                      <button
                        type="submit"
                        disabled={submit.isPending}
                        className="justify-self-start rounded-lg bg-ink px-3 py-2 text-ground"
                      >{t`Ghi nhận đã đối chiếu`}</button>
                      {submit.isError && submit.variables.id === r.id && (
                        <p role="alert">{t`Chưa xác nhận được kết quả. Hãy làm mới danh sách.`}</p>
                      )}
                    </form>
                  )}
                </article>
              );
            })
          )}
          <div className="mt-4 flex justify-between">
            <button
              type="button"
              disabled={!page}
              onClick={() => setPage(page - 1)}
            >{t`Trang trước`}</button>
            <button
              type="button"
              disabled={!fullPage || next.isFetching || (!next.isError && !next.data?.length)}
              onClick={() => setPage(page + 1)}
            >{t`Trang sau`}</button>
          </div>
        </Dialog>
      )}
    </>
  );
}
