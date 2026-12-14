import type { MessageDescriptor } from '@lingui/core';
import { msg } from '@lingui/core/macro';

/** One stop of a guide: the screen it needs, the control it lights (see `useGuideRef` names) and its short card. */
export interface FieldGuideStep {
  route?: string;
  target?: string;
  title: MessageDescriptor;
  body: MessageDescriptor;
}

/** The first-run walk through the app's main buttons, all reachable from Việc hôm nay. */
export const TOUR: FieldGuideStep[] = [
  {
    route: '/home',
    title: msg`Chào mừng đến Smart Cattle`,
    body: msg`Dạo nhanh một vòng để biết các nút chính. Đang bận thì bấm Bỏ qua.`,
  },
  {
    route: '/home',
    target: 'home.arc',
    title: msg`Ca làm hôm nay`,
    body: msg`Vòng mặt trời cho thấy giờ làm và việc đang tới. Chạm vào việc để làm từng bước rồi nộp.`,
  },
  {
    route: '/home',
    target: 'home.next',
    title: msg`Việc tiếp theo`,
    body: msg`Các việc còn lại trong ngày, xếp theo giờ.`,
  },
  {
    route: '/home',
    target: 'tab.herd',
    title: msg`Bò`,
    body: msg`Tìm bò theo mã tai, xem tình trạng từng con và ghi việc tại chuồng.`,
  },
  {
    route: '/home',
    target: 'tab.scan',
    title: msg`Nhận diện AI`,
    body: msg`Chụp da bò để AI sàng lọc viêm da nổi cục ngay tại chuồng.`,
  },
  {
    route: '/home',
    target: 'tab.support',
    title: msg`Hỗ trợ`,
    body: msg`Báo hư hỏng, thiếu vật tư hoặc khi cần người giúp.`,
  },
  {
    route: '/home',
    target: 'tab.me',
    title: msg`Tôi`,
    body: msg`Điểm tháng này, đổi mật khẩu và cài đặt.`,
  },
  {
    route: '/home',
    target: 'top.bell',
    title: msg`Thông báo`,
    body: msg`Việc mới được giao và trả lời của chủ trại hiện ở đây.`,
  },
  {
    route: '/home',
    target: 'home.assistant',
    title: msg`Trợ lý AI`,
    body: msg`Chạm để hỏi về việc và đàn bò của trại.`,
  },
  {
    route: '/home',
    target: 'top.help',
    title: msg`Xem lại bất cứ lúc nào`,
    body: msg`Chạm dấu hỏi để dạo lại hoặc xem hướng dẫn của màn đang mở.`,
  },
];

/** Short guides of the screens that carry the app's top bar, by path. */
const SCREEN_GUIDES: Record<string, FieldGuideStep[]> = {
  '/home': [
    {
      target: 'home.week',
      title: msg`Lịch tuần`,
      body: msg`Chạm một ngày để xem việc của ngày đó. Lịch tháng và việc khác cũng ở đây.`,
    },
    {
      target: 'home.arc',
      title: msg`Ca làm hôm nay`,
      body: msg`Vòng mặt trời cho thấy giờ làm và việc đang tới. Chạm vào việc để làm từng bước rồi nộp.`,
    },
    {
      target: 'home.next',
      title: msg`Việc tiếp theo`,
      body: msg`Chạm một việc để xem các bước. Việc đã xong nằm trong Lịch sử.`,
    },
    {
      target: 'home.assistant',
      title: msg`Trợ lý AI`,
      body: msg`Chạm để hỏi về việc và đàn bò của trại.`,
    },
  ],
  '/herd': [
    {
      target: 'herd.barn',
      title: msg`Đổi chuồng`,
      body: msg`Chạm tên chuồng để xem đàn ở chuồng khác.`,
    },
    {
      target: 'herd.log',
      title: msg`Ghi việc`,
      body: msg`Ghi việc vừa làm hoặc xin trước cho bò ở chuồng này.`,
    },
    {
      target: 'herd.search',
      title: msg`Tìm mã tai`,
      body: msg`Gõ mã thẻ tai để tìm nhanh một con.`,
    },
    {
      target: 'herd.list',
      title: msg`Đàn trong chuồng`,
      body: msg`Chạm một con để xem sức khoẻ, số đo và lịch sử.`,
    },
  ],
  '/support': [
    {
      target: 'support.new',
      title: msg`Gửi yêu cầu mới`,
      body: msg`Báo sự cố kèm ảnh để chủ trại xử lý.`,
    },
    {
      target: 'support.filter',
      title: msg`Lọc yêu cầu`,
      body: msg`Xem yêu cầu đang xử lý hoặc cần bạn xác nhận đã xong.`,
    },
    {
      target: 'support.history',
      title: msg`Lịch sử hỗ trợ`,
      body: msg`Các yêu cầu đã giải quyết.`,
    },
  ],
  '/me': [
    {
      target: 'me.points',
      title: msg`Điểm tháng này`,
      body: msg`Điểm cộng trừ theo kết quả chủ trại duyệt.`,
    },
    {
      target: 'me.settings',
      title: msg`Cài đặt`,
      body: msg`Đổi tên hiển thị, ngôn ngữ, thông báo và mật khẩu.`,
    },
  ],
};

/** The guide of the screen at this path, or null when it has none. */
export const screenGuideFor = (pathname: string): FieldGuideStep[] | null =>
  SCREEN_GUIDES[pathname.replace(/\/+$/, '') || '/'] ?? null;

/** Seen per account, so a shared phone still walks each worker once. */
export const fieldGuideKey = (userId: string) => `smartcattle_field_guide_v1:${userId}`;
