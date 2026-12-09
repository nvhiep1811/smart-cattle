import { useLingui } from '@lingui/react/macro';
import { Link } from 'react-router-dom';

export function AssistantRouteFailure() {
  const { t } = useLingui();

  return (
    <section className="mx-auto max-w-lg px-4 py-14 text-center" role="alert">
      <h1 className="m-0 text-xl font-semibold text-ink">{t`Chưa mở được Trợ lý AI`}</h1>
      <p className="mt-2 text-sm leading-relaxed text-ink-muted">
        {t`Tải lại trang để thử mở Trợ lý AI.`}
      </p>
      <div className="mt-4 flex flex-wrap items-center justify-center gap-4">
        <button
          type="button"
          className="min-h-10 cursor-pointer rounded-lg border-0 bg-brand px-4 font-semibold text-white hover:bg-brand-hover"
          onClick={() => window.location.reload()}
        >
          {t`Tải lại trang`}
        </button>
        <Link to="/app" className="text-brand-ink underline">
          {t`Về tổng quan`}
        </Link>
      </div>
    </section>
  );
}
