import type { MessageDescriptor } from '@lingui/core';
import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { FileText, ShieldCheck } from 'lucide-react';
import { LinkPageIcon, LinkPageShell } from '../components/LinkPageShell';

// Linked from the signup consent box. The date is the version the server records with the consent
// (FarmEmailVerificationService.TERMS_VERSION); change both together.
const VERSION = '08/11/2026';

type Kind = 'terms' | 'privacy';

const CONTENT: Record<
  Kind,
  { title: MessageDescriptor; sections: { heading: MessageDescriptor; body: MessageDescriptor }[] }
> = {
  terms: {
    title: msg`Điều khoản sử dụng`,
    sections: [
      {
        heading: msg`Tài khoản`,
        body: msg`Chủ trại đăng ký bằng email đã xác nhận và chịu trách nhiệm về các tài khoản nhân viên mình tạo hoặc mời.`,
      },
      {
        heading: msg`Gói dịch vụ`,
        body: msg`Trang trại mới dùng gói Thường miễn phí, có giới hạn số bò, nhân viên và lượt AI. Gói trả phí được mua theo kỳ và thanh toán qua payOS; khi hết hạn mà không gia hạn, trang trại quay về gói Thường, dữ liệu được giữ nguyên.`,
      },
      {
        heading: msg`Kết quả AI`,
        body: msg`Kết quả soi da và gợi ý của trợ lý chỉ để tham khảo, không thay cho chẩn đoán của bác sĩ thú y.`,
      },
      {
        heading: msg`Sử dụng hợp lệ`,
        body: msg`Không dùng hệ thống để truy cập dữ liệu của trang trại khác, gửi nội dung độc hại hay làm gián đoạn dịch vụ.`,
      },
    ],
  },
  privacy: {
    title: msg`Chính sách bảo mật`,
    sections: [
      {
        heading: msg`Dữ liệu thu thập`,
        body: msg`Email, họ tên, số điện thoại (nếu bạn nhập), tỉnh/thành và quy mô đàn của trang trại; dữ liệu đàn bò, công việc và ảnh bạn tải lên.`,
      },
      {
        heading: msg`Mục đích`,
        body: msg`Vận hành trang trại của bạn, hỗ trợ khi bạn cần, gợi ý gói phù hợp và gửi thông báo về tài khoản, thanh toán.`,
      },
      {
        heading: msg`Chia sẻ`,
        body: msg`Không bán dữ liệu. Thanh toán do payOS xử lý; SmartCattle không lưu số thẻ hay tài khoản ngân hàng của bạn.`,
      },
      {
        heading: msg`Quyền của bạn`,
        body: msg`Bạn có thể xem, sửa thông tin trong Cài đặt hoặc liên hệ support@smartcattle.vn để yêu cầu xoá, theo Nghị định 13/2023/NĐ-CP.`,
      },
    ],
  },
};

export const LegalPage: React.FC<{ kind: Kind }> = ({ kind }) => {
  const { t } = useLingui();
  const { title, sections } = CONTENT[kind];
  return (
    <LinkPageShell>
      <LinkPageIcon>
        {kind === 'terms' ? (
          <FileText className="h-6 w-6" aria-hidden />
        ) : (
          <ShieldCheck className="h-6 w-6" aria-hidden />
        )}
      </LinkPageIcon>
      <h1 className="m-0 text-xl font-black tracking-[-0.02em]">{t(title)}</h1>
      <p className="mb-0 mt-1 text-xs text-ink-muted">{t`Hiệu lực từ ${VERSION}`}</p>
      <div className="mt-5 flex flex-col gap-4">
        {sections.map((section) => (
          <section key={section.heading.id}>
            <h2 className="m-0 text-sm font-bold">{t(section.heading)}</h2>
            <p className="mb-0 mt-1 text-sm leading-6 text-ink-muted">{t(section.body)}</p>
          </section>
        ))}
      </div>
    </LinkPageShell>
  );
};
