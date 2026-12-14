import { msg } from '@lingui/core/macro';
import type { MessageDescriptor } from '@lingui/core';

/**
 * One stop of a tour: the page it stands on, the control it lights and two short lines. The control is found by the
 * name the page already gives it (its label in the reader's language), looked for in the navigation column, the top
 * bar or the page itself. A control the page does not show (no empty barn to fill, a phone without the column)
 * leaves the card in the middle of the screen, so a tour never stalls.
 */
export interface GuideStep {
  /** The page to open before this stop; none keeps the current one. */
  route?: string;
  target?: { label: MessageDescriptor; scope: 'nav' | 'header' | 'main' };
  title: MessageDescriptor;
  body: MessageDescriptor;
}

const nav = (label: MessageDescriptor) => ({ label, scope: 'nav' as const });
const main = (label: MessageDescriptor) => ({ label, scope: 'main' as const });

/** The header button that opens the guides, also the last stop of the first tour. */
export const HELP_LABEL = msg`Hướng dẫn sử dụng`;

/** The first walk round the farm portal, in the order a new owner starts: barns, cattle, people, work, review. */
export const TOUR: GuideStep[] = [
  {
    route: '/app',
    title: msg`Chào mừng đến Smart Cattle`,
    body: msg`Đi một vòng khoảng một phút để biết nên bắt đầu từ đâu.`,
  },
  {
    route: '/app/barns',
    target: nav(msg`Chuồng trại`),
    title: msg`Bắt đầu từ chuồng`,
    body: msg`Mỗi chuồng nuôi một lô bò. Mọi việc khác đều gắn với chuồng.`,
  },
  {
    route: '/app/barns',
    target: main(msg`Thêm chuồng`),
    title: msg`Thêm chuồng`,
    body: msg`Tạo chuồng đầu tiên và ghi sức chứa.`,
  },
  {
    route: '/app/barns',
    target: main(msg`Nhập bò vào`),
    title: msg`Nhập bò vào chuồng`,
    body: msg`Bấm trên một chuồng trống. Lô nuôi tự mở khi bò vào chuồng.`,
  },
  {
    route: '/app/staff',
    target: main(msg`Thêm nhân viên`),
    title: msg`Nhân viên`,
    body: msg`Thêm người làm. Họ nhận việc và ghi kết quả trên điện thoại.`,
  },
  {
    route: '/app/tasks',
    target: main(msg`Giao việc mới`),
    title: msg`Giao việc hằng ngày`,
    body: msg`Cho ăn, dọn chuồng, đo thông số: chọn giờ và người làm.`,
  },
  {
    route: '/app/approvals',
    target: nav(msg`Duyệt kết quả`),
    title: msg`Duyệt kết quả`,
    body: msg`Kết quả nhân viên gửi lên chờ bạn duyệt rồi mới vào hồ sơ bò.`,
  },
  {
    route: '/app/health',
    target: nav(msg`Sổ bệnh`),
    title: msg`Sổ bệnh`,
    body: msg`Con có dấu hiệu bệnh tự vào đây. Bạn quyết cách xử lý theo phác đồ.`,
  },
  {
    route: '/app/lots',
    target: nav(msg`Lô nuôi`),
    title: msg`Lô nuôi`,
    body: msg`Lịch chăm sóc, mô phỏng lãi và xuất bán của từng lô.`,
  },
  {
    route: '/app/inventory',
    target: main(msg`Nhập kho`),
    title: msg`Kho`,
    body: msg`Thức ăn, thuốc và vắc-xin. Kho báo trước khi sắp hết.`,
  },
  {
    route: '/app/reports',
    target: nav(msg`Báo cáo & tăng trọng`),
    title: msg`Báo cáo & tăng trọng`,
    body: msg`Tăng trọng từng con, hệ số chuyển hoá thức ăn và chi phí.`,
  },
  {
    route: '/app/assistant',
    target: nav(msg`Trợ lý AI`),
    title: msg`Trợ lý AI`,
    body: msg`Hỏi về trại hoặc nhờ soạn việc. Chỉ làm khi bạn xác nhận.`,
  },
  {
    target: { label: HELP_LABEL, scope: 'header' },
    title: msg`Xem lại bất cứ lúc nào`,
    body: msg`Bấm vào đây để dạo lại, hoặc xem hướng dẫn của trang đang mở.`,
  },
];

/** Where the first tour leaves the owner: the first thing to do. */
export const TOUR_END = '/app/barns';

/** A short tour of the page in front of the owner, by path. */
export const PAGE_GUIDES: Record<string, GuideStep[]> = {
  '/app': [
    {
      target: main(msg`Tháng trước`),
      title: msg`Thu chi trong tháng`,
      body: msg`Chuyển tháng để xem thu chi và lãi từng ngày.`,
    },
    {
      target: main(msg`Duyệt kết quả`),
      title: msg`Việc cần bạn`,
      body: msg`Kết quả chờ duyệt, ca bệnh cần quyết và kho sắp hết nằm ở đây.`,
    },
    {
      target: main(msg`Mở việc hôm nay`),
      title: msg`Việc hôm nay`,
      body: msg`Mở danh sách việc đã giao trong ngày.`,
    },
  ],
  '/app/tasks': [
    {
      target: main(msg`Giao việc mới`),
      title: msg`Giao việc mới`,
      body: msg`Chọn loại việc, giờ làm và người làm.`,
    },
    {
      target: main(msg`Giao hết theo gợi ý`),
      title: msg`Giao theo gợi ý`,
      body: msg`Giao một lần các việc lịch lô gợi ý cho hôm nay.`,
    },
    {
      target: main(msg`Mọi việc`),
      title: msg`Lọc theo trạng thái`,
      body: msg`Chưa giao, đã giao nhưng chưa xong, hay đã xong.`,
    },
    {
      target: main(msg`Theo người`),
      title: msg`Xem theo người`,
      body: msg`Xem mỗi nhân viên đang có những việc gì.`,
    },
    {
      target: main(msg`Ngày sau`),
      title: msg`Ngày khác`,
      body: msg`Lùi hoặc tiến một ngày để xem và giao trước.`,
    },
  ],
  '/app/approvals': [
    {
      target: main(msg`Chờ duyệt`),
      title: msg`Chờ duyệt`,
      body: msg`Kết quả nhân viên vừa gửi, kèm ảnh và số đo.`,
    },
    {
      target: main(msg`Lọc nhóm việc`),
      title: msg`Lọc theo nhóm`,
      body: msg`Chỉ xem chăm sóc, thú y, đo đếm hay kho.`,
    },
    {
      target: main(msg`Cần làm lại`),
      title: msg`Trả lại`,
      body: msg`Chưa đạt thì trả lại kèm ghi chú để nhân viên làm lại.`,
    },
    {
      target: main(msg`Đã duyệt`),
      title: msg`Đã duyệt`,
      body: msg`Những gì bạn đã duyệt, để xem lại khi cần.`,
    },
  ],
  '/app/cattle': [
    {
      target: main(msg`Tìm lô`),
      title: msg`Tìm lô`,
      body: msg`Hồ sơ đàn xếp theo lô. Gõ tên lô để tìm nhanh.`,
    },
    {
      target: main(msg`Đang nuôi`),
      title: msg`Đang nuôi và đã bán`,
      body: msg`Chuyển giữa các lô đang nuôi và các lô đã xuất bán.`,
    },
    {
      target: main(msg`Lịch sử`),
      title: msg`Lịch sử`,
      body: msg`Ai ghi gì, lúc nào: nhật ký của cả đàn.`,
    },
  ],
  '/app/health': [
    {
      target: main(msg`Tìm mã bò, triệu chứng, chẩn đoán`),
      title: msg`Tìm ca bệnh`,
      body: msg`Tìm theo mã bò, triệu chứng hoặc chẩn đoán.`,
    },
    {
      target: main(msg`Chờ quyết`),
      title: msg`Chờ quyết`,
      body: msg`Ca mới cần bạn chọn: theo dõi, điều trị hay cách ly.`,
    },
    {
      target: main(msg`Đang xử lý`),
      title: msg`Đang xử lý`,
      body: msg`Ca đang điều trị theo phác đồ và thời gian ngưng thuốc.`,
    },
    {
      target: main(msg`Đã đóng`),
      title: msg`Đã đóng`,
      body: msg`Ca đã khỏi hoặc đã kết thúc.`,
    },
  ],
  '/app/lots': [
    {
      target: main(msg`Danh sách lô`),
      title: msg`Danh sách lô`,
      body: msg`Mỗi lô từ ngày nhập đến ngày xuất bán.`,
    },
    {
      target: main(msg`Lịch chăm sóc`),
      title: msg`Lịch chăm sóc`,
      body: msg`Việc theo từng ngày nuôi của lô, tự đổ sang giao việc.`,
    },
    {
      target: main(msg`Phương pháp chăm sóc`),
      title: msg`Phương pháp chăm sóc`,
      body: msg`Cách nuôi và phác đồ điều trị trại tự soạn và lưu lại.`,
    },
    {
      target: main(msg`Mô phỏng lãi`),
      title: msg`Mô phỏng lãi`,
      body: msg`Nhập giá bán dự kiến để xem lãi của lô.`,
    },
    {
      target: main(msg`Xuất bán`),
      title: msg`Xuất bán`,
      body: msg`Lập phiếu bán, nhân viên cân từng con khi xuất.`,
    },
  ],
  '/app/barns': [
    {
      target: main(msg`Thêm chuồng`),
      title: msg`Thêm chuồng`,
      body: msg`Tạo chuồng mới và ghi sức chứa.`,
    },
    {
      target: main(msg`Nhập bò vào`),
      title: msg`Nhập bò vào chuồng`,
      body: msg`Chuồng trống nhận bò mới. Lô nuôi tự mở từ đây.`,
    },
    {
      target: main(msg`Lọc theo lô`),
      title: msg`Lọc theo lô`,
      body: msg`Chỉ xem các chuồng của một lô.`,
    },
    {
      target: main(msg`Thiết lập chuồng`),
      title: msg`Thiết lập chuồng`,
      body: msg`Tạm ngưng hoặc xoá chuồng khi không dùng nữa.`,
    },
  ],
  '/app/inventory': [
    {
      target: main(msg`Nhập kho`),
      title: msg`Nhập kho`,
      body: msg`Ghi hàng mới về, kèm giá để tính chi phí.`,
    },
    {
      target: main(msg`Ghi xuất, hao hụt`),
      title: msg`Ghi xuất, hao hụt`,
      body: msg`Ghi lượng đã dùng hoặc hư hỏng.`,
    },
    {
      target: main(msg`Sửa giá`),
      title: msg`Sửa giá`,
      body: msg`Giá thức ăn và thuốc dùng để tính chi phí và hệ số chuyển hoá thức ăn.`,
    },
    {
      target: main(msg`Mã tai`),
      title: msg`Mã tai`,
      body: msg`Kho mã tai để gắn cho bò mới nhập.`,
    },
  ],
  '/app/reports': [
    {
      target: main(msg`Tăng trọng & FCR`),
      title: msg`Tăng trọng & FCR`,
      body: msg`Tăng trọng mỗi ngày của lô và từng con so với mục tiêu.`,
    },
    {
      target: main(msg`Giao cân cả lô`),
      title: msg`Giao cân cả lô`,
      body: msg`Giao nhân viên cân lại cả lô để số liệu luôn mới.`,
    },
    {
      target: main(msg`Lịch sử cho ăn`),
      title: msg`Lịch sử cho ăn`,
      body: msg`Lượng thức ăn đã cho, dùng để tính hệ số chuyển hoá thức ăn.`,
    },
  ],
  '/app/assistant': [
    {
      target: main(msg`Hỏi`),
      title: msg`Hỏi`,
      body: msg`Hỏi về bò, chuồng, sức khoẻ đàn. Trợ lý đọc dữ liệu của trại.`,
    },
    {
      target: main(msg`Nhờ làm`),
      title: msg`Nhờ làm`,
      body: msg`Nhờ soạn việc. Chỉ khi bạn xác nhận thì việc mới được tạo.`,
    },
    {
      target: main(msg`Yêu cầu mẫu`),
      title: msg`Yêu cầu mẫu`,
      body: msg`Chưa biết hỏi gì thì chọn một câu mẫu.`,
    },
    {
      target: main(msg`Hội thoại mới`),
      title: msg`Hội thoại mới`,
      body: msg`Mở cuộc trò chuyện mới, các cuộc cũ vẫn được giữ.`,
    },
  ],
  '/app/staff': [
    {
      target: main(msg`Thêm nhân viên`),
      title: msg`Thêm nhân viên`,
      body: msg`Tạo tài khoản bằng mã kích hoạt và phân chuồng phụ trách.`,
    },
    {
      target: main(msg`Lọc trạng thái`),
      title: msg`Trạng thái`,
      body: msg`Đang làm, chờ kích hoạt, tạm khoá hay đã nghỉ.`,
    },
    {
      target: main(msg`Giao việc hôm nay`),
      title: msg`Giao việc cho người này`,
      body: msg`Giao nhanh một việc cho nhân viên đang xem.`,
    },
    {
      target: main(msg`Mã đặt lại mật khẩu`),
      title: msg`Quên mật khẩu`,
      body: msg`Cấp mã để nhân viên tự đặt lại mật khẩu trên điện thoại.`,
    },
  ],
  '/app/support': [
    {
      target: main(msg`Tạo yêu cầu`),
      title: msg`Gửi yêu cầu hỗ trợ`,
      body: msg`Gặp lỗi hay cần hỏi thì gửi ở đây, kèm ảnh nếu có.`,
    },
    {
      target: main(msg`Đang mở`),
      title: msg`Theo dõi phản hồi`,
      body: msg`Yêu cầu đang mở và câu trả lời của đội hỗ trợ.`,
    },
  ],
};

/** The path a page guide is kept under: no trailing slash. */
export const guideFor = (pathname: string): GuideStep[] | null =>
  PAGE_GUIDES[pathname.replace(/\/+$/, '') || '/'] ?? null;
