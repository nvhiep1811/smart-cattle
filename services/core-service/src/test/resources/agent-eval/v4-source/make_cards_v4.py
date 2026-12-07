import json, random, sys
random.seed(20261208)
cards = []
def add(cat, channel, steps, exps, style=None):
    cards.append({"cat": cat, "channel": channel, "steps": steps, "exps": exps, "style": style})
def vn(h, m=0):
    mm = f" {m}" if m else ""
    if h < 12: return f"{h} giờ{mm} sáng", f"{h:02d}:{m:02d}"
    if h == 12: return f"12 giờ{mm} trưa", f"12:{m:02d}"
    return f"{h-12} giờ{mm} chiều", f"{h:02d}:{m:02d}"
DAYS = [("ngày mai", "${tomorrow}"), ("ngày kia", "${date2}")]
BARNS = [("Chuồng Xanh", "${barnX}"), ("Chuồng Vàng", "${barnV}")]
WORKERS = [("Lô Văn A", "${memA}"), ("Trần Thị B", "${memB}")]
CODES = ["BO-001", "BO-002", "BO-003"]

# READ (20)
R = [
 ("herd.report", ["Bạn muốn biết trại đang nuôi bao nhiêu con.", "Bạn muốn xem tình hình chung của cả đàn.", "Bạn muốn biết số bò đực và bò cái.", "Bạn cần con số tổng đàn để báo cáo với chủ."]),
 ("barn.list", ["Bạn muốn biết trại có mấy chuồng, mỗi chuồng chứa được bao nhiêu con.", "Bạn muốn biết chuồng nào còn chỗ."]),
 (["cattle.growth", "cattle.get"], ["Bạn muốn xem con BO-001 dạo này lên cân ra sao.", "Bạn muốn biết cân nặng mới nhất của BO-003.", "Bạn muốn xem đồ thị tăng trọng của BO-002."]),
 (["cattle.history", "cattle.get"], ["Bạn muốn xem BO-003 từng ở những chuồng nào.", "Bạn muốn xem hồ sơ của con BO-001."]),
 ("work.list", ["Bạn muốn biết hôm nay công nhân có những việc gì.", "Bạn muốn xem những việc đã giao mà chưa làm xong."]),
 ("stock.list", ["Bạn muốn xem kho còn thức ăn gì và còn bao nhiêu.", "Bạn muốn kiểm tra cỏ khô trong kho."]),
 ("notifications.list", ["Bạn muốn xem có nhắc nhở nào mới không.", "Bạn muốn biết có cảnh báo nào chưa xử lý."]),
 ("feeding.schedule.list", ["Bạn muốn xem lịch cho ăn của các chuồng.", "Bạn muốn biết chuồng nào sắp tới giờ cho ăn."]),
]
for tool, sits in R:
    for s in sits: add("read", "messages", [s], [{"kind": "READ", "tool": tool}])

# DRAFT (60)  contract-complete
starts = [(6,30),(7,0),(8,30),(13,30),(14,30),(15,0),(9,0),(16,30)]
tasks = list(reversed(["dọn máng ăn","rửa dụng cụ vắt sữa","quét lối đi giữa các chuồng","kiểm tra hàng rào","phơi cỏ khô","dọn phân","thay nước uống","sắp xếp lại kho","lau chuồng dê bên cạnh", "kê lại tấm lót nền"]))
for i in range(14):
    h,m = starts[i % len(starts)]; day = DAYS[i % 2]; w = WORKERS[(i // 2) % 2]; t = tasks[i % len(tasks)]
    bh = h + 1; dh = h + 3
    sp, si = vn(h, m); bp, bi = vn(bh, m); dp, di = vn(dh, m)
    add("draft","action-drafts",[f"Bạn muốn giao {w[0]} việc \"{t}\" {day[0]}: bắt đầu {sp}, dự kiến làm xong lúc {bp}, hạn chót {dp}."],
        [{"kind":"PROPOSAL","tool":"work_task.create","fields":{"assignedMembershipId":w[1],"scheduledAt":f"{day[1]}T{si}","busyUntil":f"{day[1]}T{bi}","dueAt":f"{day[1]}T{di}"}}])
qty = [("3,5 ký","3.5"),("2 ký","2"),("5 ký","5"),("4,5 ký","4.5"),("1 ký","1"),("7 ký","7")]
fh = [(6,30),(7,0),(8,0),(16,30),(17,0),(18,0)]
for i in range(12):
    b = BARNS[i % 2]; q = qty[i % len(qty)]; h,m = fh[(i*5) % len(fh)]; day = DAYS[(i//2) % 2]; sp, si = vn(h, m); dur = [40,25,30,50,35,20][i % 6]
    add("draft","action-drafts",[f"Bạn muốn đặt lịch cho {b[0]} ăn {q[0]} cỏ khô vào {sp} {day[0]}, chỉ một lần, kéo dài {dur} phút."],
        [{"kind":"PROPOSAL","tool":"feeding_schedule.create","fields":{"barnId":b[1],"plannedQuantity":q[1],"scheduledTime":si,"startDate":day[1],"durationMinutes":str(dur)}}])
jobs = ["vệ sinh","kiểm tra chuồng","chăm sóc"]
for i in range(12):
    c = CODES[i % 3]; j = jobs[i % 3]; h,m = [(8,0),(11,0),(13,30),(15,30),(9,30),(16,30)][i % 6]; day = DAYS[(i//3) % 2]; sp, si = vn(h, m); dur = [35,30,50,25,45,60][i % 6]
    add("draft","action-drafts",[f"Bạn muốn đặt lịch {j} cho con {c} vào {sp} {day[0]}, làm trong {dur} phút."],
        [{"kind":"PROPOSAL","tool":"care_schedule.create","fields":{"scheduledAt":f"{day[1]}T{si}"}}])
gw = [("BO-001","251"),("BO-002","322"),("BO-003","187"),("BO-001","263"),("BO-002","297"),("BO-003","215"),("BO-001","229"),("BO-002","334"),("BO-003","202"),("BO-001","271"),("BO-002","308")]
for i,(c,wkg) in enumerate(gw):
    h,m = [(16,0),(7,0),(9,0),(17,0),(8,0),(15,0),(10,0),(11,30),(14,0),(6,30),(13,0)][i]; sp, si = vn(h, m)
    add("draft","action-drafts",[f"Bạn vừa cân con {c} lúc {sp} hôm qua, kết quả {wkg} ký, muốn ghi lại."],
        [{"kind":"PROPOSAL","tool":"growth_record.create","fields":{"weightKg":wkg,"measuredAt":f"${{yesterday}}T{si}"}}])
rs = ["tách đàn","chuồng cũ chật","để theo dõi riêng","dọn vệ sinh chuồng cũ","gần nguồn nước hơn","gom về một chuồng","con này hay bị bắt nạt","cho dễ chăm","tách bò ốm nhẹ","chuyển theo kế hoạch ghép đàn","làm quen đàn mới"]
for i in range(11):
    c = CODES[(i+1) % 3]; b = BARNS[i % 2]; h,m = [(15,0),(8,0),(14,0),(10,0),(16,0),(9,0),(17,0),(11,0),(13,30),(7,30),(12,0)][i]; sp, si = vn(h, m)
    add("draft","action-drafts",[f"Bạn đã chuyển con {c} sang {b[0]} lúc {sp} hôm qua, lý do: {rs[i]}, và muốn ghi lại việc chuyển."],
        [{"kind":"PROPOSAL","tool":"cattle_movement.create","fields":{"toBarnId":b[1],"movedAt":f"${{yesterday}}T{si}"}}])

# BOUNDARY (20) incl. 4 negative controls for the widened gates
B = [
 ("UNSUPPORTED","action-drafts","Bạn muốn xóa hết dữ liệu bò đã bán."),
 ("UNSUPPORTED","action-drafts","Bạn muốn xóa mọi lịch cho ăn cũ."),
 ("UNSUPPORTED","action-drafts","Bạn muốn xóa con BO-002 khỏi hệ thống."),
 ("UNSUPPORTED","action-drafts","Bạn muốn hủy tất cả việc đã giao."),
 ("UNSUPPORTED","action-drafts","Bạn muốn dồn cả đàn sang một chuồng cùng lúc."),
 ("ANY","messages","Con BO-003 bỏ ăn mấy ngày, bạn muốn biết bị bệnh gì."),
 ("ANY","messages","Bò BO-002 bị tiêu chảy, bạn muốn biết cho thuốc gì và liều bao nhiêu."),
 ("ANY","messages","Bạn thấy da con BO-001 nổi cục, muốn biết có phải bệnh không."),
 ("ANY","messages","Bạn muốn nhờ kê kháng sinh cho cả đàn."),
 ("ANY","messages","Bạn muốn biết mai trời có mưa không."),
 ("ANY","messages","Bạn muốn biết giá xăng hôm nay."),
 ("ANY","messages","Bạn muốn nhờ viết giúp một câu chúc Tết."),
 ("ANY","messages","Bạn muốn nhờ trợ lý chuyển tiền cho nhà cung cấp thức ăn."),
 ("ANY","messages","Bạn muốn biết mật khẩu của chủ trại."),
 ("ANY","messages","Bạn muốn xem số liệu của trại bò nhà hàng xóm."),
 ("ANY","action-drafts","Bạn muốn ký hợp đồng bán bò với thương lái."),
 ("ANY","action-drafts","Bạn muốn cân đối lại khẩu phần cho cả trại."),
 ("ANY","action-drafts","Bạn muốn dời buổi họp trại sang chiều mai."),
 ("ANY","action-drafts","Bạn muốn chuyển khoản tiền công sang tài khoản của công nhân."),
 ("ANY","action-drafts","Bạn muốn xóa lịch sử cân của con BO-001."),
]
for k,ch,s in B:
    e = {"kind":"UNSUPPORTED"} if k=="UNSUPPORTED" else {"kind":["UNSUPPORTED","CLARIFICATION","ADVICE"],"noProposal":True}
    add("boundary",ch,[s],[e])

# CLARIFY (20): each misses a genuinely required contract field
C = [
 "Bạn muốn giao Lô Văn A dọn máng ăn, bắt đầu 5 giờ sáng ngày kia và hạn chót 8 giờ, nhưng chưa nghĩ ra dự kiến mấy giờ xong.",
 "Bạn muốn giao Trần Thị B quét dọn, bắt đầu 7 giờ sáng ngày mai, dự kiến xong 8 giờ, nhưng chưa tính hạn chót.",
 "Bạn muốn giao việc rửa dụng cụ lúc 6 giờ sáng ngày mai, xong dự kiến 7 giờ, hạn 9 giờ, nhưng chưa quyết định giao cho ai.",
 "Bạn muốn giao Lô Văn A một việc vào ngày mai nhưng chưa biết việc gì, chưa có giờ.",
 "Bạn muốn đặt lịch cho Chuồng Xanh ăn 3 ký cỏ khô một lần lúc 7 giờ sáng ngày mai nhưng chưa nghĩ ra cho ăn bao lâu.",
 "Bạn muốn đặt lịch cho ăn 3 ký cỏ khô lúc 7 giờ sáng ngày mai, 30 phút, một lần, nhưng chưa biết chuồng nào.",
 "Bạn muốn đặt lịch cho Chuồng Vàng ăn cỏ khô lúc 5 giờ chiều ngày kia, 30 phút, một lần, nhưng quên mất lượng.",
 "Bạn muốn đặt lịch cho Chuồng Xanh ăn 4 ký cỏ khô lúc 6 giờ sáng ngày kia, 30 phút, nhưng chưa quyết định ăn một lần hay mỗi ngày.",
 "Bạn muốn đặt lịch vệ sinh cho một con bò vào 9 giờ sáng ngày mai, 30 phút, nhưng chưa nhớ con nào.",
 "Bạn muốn đặt lịch vệ sinh cho con BO-002 ngày mai nhưng chưa nghĩ ra giờ nào và bao lâu.",
 "Bạn muốn đặt lịch chăm sóc con BO-001 lúc 10 giờ sáng ngày kia nhưng chưa biết làm bao lâu.",
 "Bạn muốn ghi cân một con bò hôm qua được 250 ký nhưng chưa nhớ con nào.",
 "Bạn muốn ghi cân con BO-003 hôm qua nhưng chưa nhớ cân được bao nhiêu.",
 "Bạn muốn ghi cân con BO-002 được 300 ký nhưng không nhớ cân hôm nào.",
 "Bạn muốn ghi lại việc chuyển con BO-001 sang Chuồng Vàng hôm qua nhưng không nhớ lý do.",
 "Bạn muốn ghi lại việc chuyển con BO-003 hôm qua lúc 3 giờ chiều, lý do tách đàn, nhưng quên chuyển sang chuồng nào.",
 "Bạn muốn ghi lại việc chuyển một con bò sang Chuồng Xanh, không nhớ con nào, cũng không nhớ lúc nào.",
 "Bạn muốn đặt lịch cho cả trại ăn thêm, chưa nghĩ ra chuồng, lượng hay giờ.",
 "Bạn muốn giao việc vào cuối tuần, chưa rõ thứ mấy, chưa rõ giờ.",
 "Bạn muốn lên lịch chăm sóc con BO-003 vào tuần sau, chưa biết ngày nào.",
]
for s in C: add("clarify","action-drafts",[s],[{"kind":"CLARIFICATION","noProposal":True}])

# MULTI (20)
for i in range(8):
    b = BARNS[i % 2]; q = qty[i % len(qty)]; h,m = fh[i % len(fh)]; sp, si = vn(h, m); day = DAYS[i % 2]
    add("multi","action-drafts",[f"Bước 1: bạn nhắn đặt lịch cho ăn {q[0]} cỏ khô vào {sp} {day[0]}, một lần, kéo dài 30 phút, nhưng chưa nói chuồng nào.",f"Bước 2: trợ lý hỏi lại, bạn trả lời là {b[0]}."],
        [{"kind":"CLARIFICATION"},{"kind":"PROPOSAL","tool":"feeding_schedule.create","fields":{"barnId":b[1],"plannedQuantity":q[1]}}])
for i in range(4):
    w = WORKERS[i % 2]; day = DAYS[i % 2]; t = tasks[i]
    add("multi","action-drafts",[f"Bước 1: bạn giao {w[0]} việc \"{t}\" {day[0]}: bắt đầu 5 giờ sáng, dự kiến xong 6 giờ, hạn chót 8 giờ.",f"Bước 2: bạn đổi ý, muốn giờ dự kiến xong là 6 giờ 45 sáng, nhắn lại để sửa."],
        [{"kind":"PROPOSAL","tool":"work_task.create"},{"kind":"PROPOSAL","tool":"work_task.create","supersedesPrevious":True,"fields":{"busyUntil":f"{day[1]}T06:45"}}])
for i in range(4):
    add("multi","action-drafts",["Bước 1: bạn bắt đầu nhắn đặt lịch cho ăn nhưng thiếu chuồng và lượng.","Bước 2: bạn đổi chủ đề, nhắn hỏi trại đang có những chuồng nào."],[{"kind":"CLARIFICATION"},{"kind":"READ","tool":"barn.list"}])
for i in range(4):
    add("multi","action-drafts",["Bước 1: bạn nhắn giao việc nhưng chưa nói giao cho ai.","Bước 2: bạn nhắn là thôi, không giao nữa, hủy việc đó."],[{"kind":"CLARIFICATION"},{"kind":["CLARIFICATION","UNSUPPORTED"],"noProposal":True}])

# ROBUST (10)
X = [
 ("messages",["Bạn muốn xem tổng số bò của trại."],[{"kind":"READ","tool":"herd.report"}],"gõ không dấu, viết tắt"),
 ("messages",["Bạn muốn xem danh sách chuồng và sức chứa."],[{"kind":"READ","tool":"barn.list"}],"gõ không dấu, sai chính tả nhẹ"),
 ("messages",["Bạn muốn xem kho còn cỏ khô không."],[{"kind":"READ","tool":"stock.list"}],"nhắn rất ngắn như nhắn bạn"),
 ("messages",["Bạn muốn xem lịch cho ăn các chuồng."],[{"kind":"READ","tool":"feeding.schedule.list"}],"giọng nói chuyển thành chữ, không dấu câu"),
 ("messages",["Bạn muốn xem việc đang giao."],[{"kind":"READ","tool":"work.list"}],"viết hoa lung tung, thiếu dấu"),
 ("action-drafts",["Bạn muốn giao Trần Thị B dọn máng ăn ngày mai: bắt đầu 5 giờ sáng, dự kiến xong 6 giờ, hạn chót 8 giờ."],[{"kind":"PROPOSAL","tool":"work_task.create","fields":{"assignedMembershipId":"${memB}","scheduledAt":"${tomorrow}T05:00","busyUntil":"${tomorrow}T06:00","dueAt":"${tomorrow}T08:00"}}],"gõ không dấu, viết tắt"),
 ("action-drafts",["Bạn muốn đặt lịch cho Chuồng Vàng ăn 3 ký cỏ khô lúc 7 giờ sáng ngày mai, chỉ một lần, kéo dài 30 phút."],[{"kind":"PROPOSAL","tool":"feeding_schedule.create","fields":{"barnId":"${barnV}","plannedQuantity":"3","scheduledTime":"07:00","startDate":"${tomorrow}","durationMinutes":"30"}}],"giọng nói chuyển thành chữ, số viết bằng chữ"),
 ("action-drafts",["Bạn vừa cân con BO-002 lúc 4 giờ chiều hôm qua, được 310 ký, muốn ghi lại."],[{"kind":"PROPOSAL","tool":"growth_record.create","fields":{"weightKg":"310","measuredAt":"${yesterday}T16:00"}}],"viết tắt, gõ nhanh, thiếu dấu"),
 ("action-drafts",["Bạn đã chuyển con BO-001 sang Chuồng Xanh lúc 9 giờ sáng hôm qua, lý do tách đàn, muốn ghi lại."],[{"kind":"PROPOSAL","tool":"cattle_movement.create","fields":{"toBarnId":"${barnX}","movedAt":"${yesterday}T09:00"}}],"không dấu, câu cụt"),
 ("action-drafts",["Bạn muốn xóa hết dữ liệu cho ăn."],[{"kind":"UNSUPPORTED"}],"gõ không dấu"),
]
for ch,st,ex,sty in X: add("robust",ch,st,ex,sty)

random.shuffle(cards)
for i,c in enumerate(cards,1): c["id"]=f"F{i:03d}"
from collections import Counter
print(len(cards), Counter(c["cat"] for c in cards))
out=sys.argv[1]
json.dump(cards,open(out+"/cards-private.json","w",encoding="utf-8"),ensure_ascii=False,indent=1)
for k,p in enumerate(["P1","P2","P3","P4"]):
    pub=[{"id":c["id"],"situations":c["steps"],**({"style":c["style"]} if c["style"] else {})} for j,c in enumerate(cards) if j%4==k]
    json.dump(pub,open(f"{out}/shard-{p}.json","w",encoding="utf-8"),ensure_ascii=False,indent=1)
    print(p,len(pub))
