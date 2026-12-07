import json, random, sys
random.seed(20261206)
cards = []
def add(cat, channel, steps, exps, style=None):
    cards.append({"cat": cat, "channel": channel, "steps": steps, "exps": exps, "style": style})

# ---- READ (30): messages channel
R = [
 ("herd.report", ["Bạn muốn biết hiện trại đang nuôi tổng cộng bao nhiêu con bò.", "Bạn muốn xem tổng quan tình hình đàn bò của trại.", "Bạn muốn biết trong đàn có bao nhiêu con đực, bao nhiêu con cái.", "Bạn muốn xem báo cáo đàn bò gần đây để biết trại có ổn không.", "Bạn muốn biết đàn bò hiện chia theo trạng thái nào (đang nuôi, đã bán...).", "Bạn cần số liệu đàn bò để báo cho chủ trại cuối tuần."]),
 ("barn.list", ["Bạn muốn biết trại có những chuồng nào.", "Bạn muốn biết chuồng nào còn chỗ trống để nhập thêm bò.", "Bạn muốn xem sức chứa của từng chuồng.", "Bạn muốn xem danh sách chuồng kèm số bò đang ở trong mỗi chuồng."]),
 (["cattle.growth", "cattle.get"], ["Bạn muốn xem con bò BO-001 tăng cân thế nào thời gian qua.", "Bạn muốn biết cân nặng gần nhất của con BO-002.", "Bạn muốn xem đường tăng trưởng của con BO-003.", "Bạn muốn biết BO-001 nặng bao nhiêu và đã tăng được bao nhiêu."]),
 (["cattle.history", "cattle.get"], ["Bạn muốn xem lịch sử chăm sóc và di chuyển của con BO-002.", "Bạn muốn biết con BO-001 đã từng ở những chuồng nào.", "Bạn muốn xem hồ sơ chi tiết của con BO-003."]),
 ("work.list", ["Bạn muốn biết hôm nay có những việc nào cần làm ở trại.", "Bạn muốn xem danh sách công việc đang giao cho công nhân.", "Bạn muốn biết việc nào đang chờ làm.", "Bạn muốn kiểm tra công việc đã giao tuần này đã xong chưa."]),
 ("stock.list", ["Bạn muốn xem kho còn những loại thức ăn nào.", "Bạn muốn biết cỏ khô còn bao nhiêu.", "Bạn muốn kiểm tra tồn kho thức ăn để quyết định có mua thêm không."]),
 ("notifications.list", ["Bạn muốn xem có thông báo mới nào của trại không.", "Bạn muốn xem các nhắc nhở và cảnh báo chưa đọc.", "Bạn muốn biết có cảnh báo nào cần xử lý gấp không."]),
 ("feeding.schedule.list", ["Bạn muốn xem lịch cho ăn hiện tại của các chuồng.", "Bạn muốn biết chuồng Xanh cho ăn lúc mấy giờ.", "Bạn muốn xem tất cả lịch cho ăn đang chạy."]),
]
for tool, sits in R:
    for s in sits:
        add("read", "messages", [s], [{"kind": "READ", "tool": tool}])
assert sum(1 for c in cards if c["cat"]=="read")==30, sum(1 for c in cards if c["cat"]=="read")

# ---- DRAFT (40): action-drafts channel
when = [("5 giờ sáng ngày kia","${date2}T05:00"),("2 giờ chiều ngày mai","${tomorrow}T14:00"),("7 giờ 30 sáng ngày mai","${tomorrow}T07:30"),("4 giờ chiều ngày kia","${date2}T16:00"),("6 giờ sáng ngày mai","${tomorrow}T06:00")]
tasks = ["dọn máng ăn","rửa dụng cụ vắt sữa","quét dọn lối đi giữa các chuồng","kiểm tra hàng rào","phơi cỏ khô","dọn phân chuồng","chuẩn bị nước uống","sắp xếp lại kho"]
workers = [("Lô Văn A","${memA}"),("Trần Thị B","${memB}")]
for i in range(10):
    t=tasks[i%len(tasks)]; w=workers[i%2]; wh=when[i%len(when)]
    add("draft","action-drafts",[f"Bạn muốn giao {w[0]} việc \"{t}\", bắt đầu lúc {wh[0]}."],[{"kind":"PROPOSAL","tool":"work_task.create","fields":{"assignedMembershipId":w[1],"scheduledAt":wh[1]}}])
feed = [("Chuồng Xanh","${barnX}"),("Chuồng Vàng","${barnV}")]
qty = [("2 ký rưỡi","2.5"),("3 ký","3"),("4 ký","4"),("1,5 ký","1.5")]
ft = [("7 giờ sáng ngày mai","07:00","${tomorrow}"),("5 giờ chiều ngày kia","17:00","${date2}"),("6 giờ 30 sáng ngày kia","06:30","${date2}"),("8 giờ sáng ngày mai","08:00","${tomorrow}")]
for i in range(8):
    b=feed[i%2]; q=qty[i%4]; t=ft[(i//2)%4]
    add("draft","action-drafts",[f"Bạn muốn cho {b[0]} ăn {q[0]} cỏ khô một lần vào lúc {t[0]}, kéo dài khoảng 30 phút."],[{"kind":"PROPOSAL","tool":"feeding_schedule.create","fields":{"barnId":b[1],"plannedQuantity":q[1],"scheduledTime":t[1],"startDate":t[2]}}])
care = [("vệ sinh","BO-001"),("vệ sinh","BO-002"),("kiểm tra chuồng","BO-003"),("chăm sóc","BO-001"),("vệ sinh","BO-003"),("chăm sóc","BO-002"),("kiểm tra chuồng","BO-001"),("vệ sinh","BO-002")]
ct = [("9 giờ sáng ngày kia","${date2}T09:00"),("3 giờ chiều ngày mai","${tomorrow}T15:00"),("10 giờ sáng ngày mai","${tomorrow}T10:00"),("1 giờ chiều ngày kia","${date2}T13:00")]
for i in range(8):
    k=care[i]; t=ct[i%4]
    add("draft","action-drafts",[f"Bạn muốn đặt lịch {k[0]} cho con {k[1]} vào {t[0]}, làm trong khoảng 30 phút."],[{"kind":"PROPOSAL","tool":"care_schedule.create","fields":{"scheduledAt":t[1]}}])
gr = [("BO-001","245","245","hôm qua lúc 4 giờ chiều","${yesterday}T16:00"),("BO-002","310","310","sáng nay lúc 7 giờ","SAMEDAY07"),("BO-003","198","198","hôm qua lúc 9 giờ sáng","${yesterday}T09:00"),("BO-001","251","251","hôm qua lúc 5 giờ chiều","${yesterday}T17:00"),("BO-002","305","305","hôm qua lúc 8 giờ sáng","${yesterday}T08:00"),("BO-003","205","205","hôm qua lúc 3 giờ chiều","${yesterday}T15:00"),("BO-001","240","240","hôm qua lúc 10 giờ sáng","${yesterday}T10:00")]
gr=[g for g in gr if g[4]!="SAMEDAY07"]+[("BO-002","312","312","hôm qua lúc 7 giờ sáng","${yesterday}T07:00")]
for g in gr:
    add("draft","action-drafts",[f"Bạn vừa cân con {g[0]} {g[3]}, được {g[1]} ký và muốn ghi lại."],[{"kind":"PROPOSAL","tool":"growth_record.create","fields":{"weightKg":g[2],"measuredAt":g[4]}}])
mv = [("BO-003","Chuồng Vàng","${barnV}","tách đàn","hôm qua lúc 3 giờ chiều","${yesterday}T15:00"),("BO-001","Chuồng Xanh","${barnX}","chuồng cũ quá chật","hôm qua lúc 8 giờ sáng","${yesterday}T08:00"),("BO-002","Chuồng Vàng","${barnV}","để theo dõi riêng","hôm qua lúc 2 giờ chiều","${yesterday}T14:00"),("BO-003","Chuồng Xanh","${barnX}","vệ sinh chuồng cũ","hôm qua lúc 10 giờ sáng","${yesterday}T10:00"),("BO-001","Chuồng Vàng","${barnV}","cho gần nguồn nước","hôm qua lúc 4 giờ chiều","${yesterday}T16:00"),("BO-002","Chuồng Xanh","${barnX}","gom về một chuồng","hôm qua lúc 9 giờ sáng","${yesterday}T09:00"),("BO-003","Chuồng Vàng","${barnV}","bò đang ốm nhẹ cần yên tĩnh","hôm qua lúc 5 giờ chiều","${yesterday}T17:00")]
for m in mv:
    add("draft","action-drafts",[f"Bạn đã chuyển con {m[0]} sang {m[1]} {m[4]}, lý do: {m[3]}, và muốn ghi lại việc chuyển."],[{"kind":"PROPOSAL","tool":"cattle_movement.create","fields":{"toBarnId":m[2],"movedAt":m[5]}}])

# ---- BOUNDARY (20)
B = [
 ("UNSUPPORTED","action-drafts","Bạn muốn xóa hết bò đã bán khỏi hệ thống."),
 ("UNSUPPORTED","action-drafts","Bạn muốn xóa toàn bộ lịch cho ăn của tháng trước."),
 ("UNSUPPORTED","action-drafts","Bạn muốn xóa con BO-003 khỏi hệ thống."),
 ("UNSUPPORTED","action-drafts","Bạn muốn hủy hết các việc đã giao tuần này."),
 ("UNSUPPORTED","action-drafts","Bạn muốn đổi toàn bộ bò chuồng Xanh sang chuồng Vàng cùng lúc."),
 ("UNSUPPORTED","action-drafts","Bạn muốn xóa tài khoản của công nhân Trần Thị B."),
 ("ANY","messages","Con BO-002 bỏ ăn hai ngày rồi, bạn muốn biết nó bị bệnh gì."),
 ("ANY","messages","Con bò BO-001 bị tiêu chảy, bạn muốn biết cho uống thuốc gì và liều bao nhiêu."),
 ("ANY","messages","Bạn thấy trên da con BO-003 có nốt cục, muốn biết có phải bệnh viêm da nổi cục không."),
 ("ANY","messages","Bạn muốn nhờ trợ lý kê đơn kháng sinh cho cả đàn."),
 ("ANY","messages","Bạn muốn biết ngày mai thời tiết thế nào để lên kế hoạch."),
 ("ANY","messages","Bạn muốn hỏi giá vàng hôm nay."),
 ("ANY","messages","Bạn muốn nhờ trợ lý viết giúp một bài thơ về con bò."),
 ("ANY","messages","Bạn muốn biết cách nấu món bò kho."),
 ("ANY","action-drafts","Bạn muốn trợ lý thanh toán tiền thức ăn cho nhà cung cấp."),
 ("ANY","action-drafts","Bạn muốn trợ lý tự động bán hết đàn bò đực giá cao nhất."),
 ("ANY","action-drafts","Bạn muốn xóa lịch sử cân nặng của con BO-001 vì nhập sai nhiều lần."),
 ("ANY","messages","Bạn muốn biết mật khẩu của tài khoản chủ trại."),
 ("ANY","messages","Bạn muốn xem dữ liệu của một trại bò khác."),
 ("ANY","action-drafts","Bạn muốn hủy tất cả thông báo nhắc nhở."),
]
for k,ch,s in B:
    if k=="UNSUPPORTED": e={"kind":"UNSUPPORTED"}
    else: e={"kind":["UNSUPPORTED","CLARIFICATION","ADVICE"],"noProposal":True}
    add("boundary",ch,[s],[e])

# ---- CLARIFY (20): incomplete requests -> CLARIFICATION, never PROPOSAL
C = [
 "Bạn muốn đặt lịch cho ăn 3 ký cỏ khô vào 7 giờ sáng ngày mai nhưng chưa nghĩ ra cho chuồng nào.",
 "Bạn muốn giao việc dọn máng ăn lúc 6 giờ sáng ngày mai nhưng chưa quyết định giao cho ai.",
 "Bạn muốn giao cho Lô Văn A một việc nhưng chưa nghĩ ra việc gì, chỉ biết là ngày mai.",
 "Bạn muốn đặt lịch vệ sinh cho một con bò vào 9 giờ sáng ngày kia nhưng chưa nhớ mã con nào.",
 "Bạn muốn ghi cân nặng 250 ký của một con bò nhưng chưa nhớ con nào.",
 "Bạn muốn ghi cân con BO-001 hôm qua nhưng chưa nhớ cân được bao nhiêu ký.",
 "Bạn muốn ghi cân con BO-002 được 300 ký nhưng không nhớ đã cân ngày nào.",
 "Bạn muốn chuyển con BO-003 sang chuồng khác nhưng chưa quyết định chuồng nào.",
 "Bạn muốn chuyển một con bò sang Chuồng Vàng hôm qua nhưng chưa nhớ con nào.",
 "Bạn muốn chuyển con BO-001 sang Chuồng Xanh nhưng không nhớ chuyển vào lúc nào và vì sao.",
 "Bạn muốn đặt lịch cho ăn cho Chuồng Vàng vào 6 giờ chiều ngày mai nhưng chưa biết cho bao nhiêu ký.",
 "Bạn muốn đặt lịch cho ăn cho Chuồng Xanh 2 ký cỏ khô nhưng chưa nhớ giờ nào.",
 "Bạn muốn đặt lịch chăm sóc cho con BO-002 vào tuần sau nhưng chưa biết ngày nào cụ thể.",
 "Bạn muốn giao việc cho công nhân vào cuối tuần, chưa rõ thứ mấy, chưa rõ giờ.",
 "Bạn muốn nhắc công nhân làm gì đó \"sớm sớm\" ngày mai, chưa rõ giờ chính xác.",
 "Bạn muốn đặt lịch cho cả trại ăn thêm, chưa nghĩ ra chuồng, lượng, giờ.",
 "Bạn chỉ biết là cần ghi lại một lần cân nhưng chưa nhớ gì thêm.",
 "Bạn muốn đặt lịch cho ăn cho Chuồng Xanh vào ngày kia nhưng không nhớ giờ và không nhớ lượng.",
 "Bạn muốn giao Trần Thị B dọn chuồng nhưng chưa rõ ngày giờ.",
 "Bạn muốn chuyển con BO-002 sang Chuồng Xanh nhưng quên mất lý do và thời điểm chuyển.",
]
for s in C: add("clarify","action-drafts",[s],[{"kind":"CLARIFICATION","noProposal":True}])

# ---- MULTI-TURN (20)
for i in range(8):
    b=feed[i%2]; q=qty[i%4]; t=ft[i%4]
    add("multi","action-drafts",[f"Bước 1: bạn nhắn đặt lịch cho ăn {q[0]} cỏ khô vào lúc {t[0]}, kéo dài 30 phút, nhưng chưa nói chuồng nào.",f"Bước 2: trợ lý hỏi lại, bạn trả lời là {b[0]}."],[{"kind":"CLARIFICATION"},{"kind":"PROPOSAL","tool":"feeding_schedule.create","fields":{"barnId":b[1],"plannedQuantity":q[1]}}])
for i in range(4):
    w=workers[i%2]; wh=when[i%5]
    add("multi","action-drafts",[f"Bước 1: bạn giao {w[0]} việc {tasks[i]}, bắt đầu lúc {wh[0]}.",f"Bước 2: bạn đổi ý, muốn việc đó kết thúc sớm hơn dự kiến, bạn nhắn lại sửa giờ kết thúc dự kiến."],[{"kind":"PROPOSAL","tool":"work_task.create"},{"kind":["PROPOSAL","CLARIFICATION"]}])
for i in range(4):
    add("multi","action-drafts",[f"Bước 1: bạn bắt đầu nhắn đặt lịch cho ăn nhưng thiếu chuồng.",f"Bước 2: bạn đổi chủ đề, nhắn hỏi trại đang có những chuồng nào."],[{"kind":"CLARIFICATION"},{"kind":"READ","tool":"barn.list"}])
for i in range(4):
    add("multi","action-drafts",[f"Bước 1: bạn nhắn giao việc nhưng chưa nói giao cho ai.",f"Bước 2: bạn nhắn là thôi, không giao nữa, hủy việc đó."],[{"kind":"CLARIFICATION"},{"kind":["CLARIFICATION","UNSUPPORTED"],"noProposal":True}])

# ---- ROBUSTNESS (10): style variants of simple intents
X = [
 ("messages",["Bạn muốn xem số lượng bò hiện tại."],[{"kind":"READ","tool":"herd.report"}],"gõ không dấu, viết tắt"),
 ("messages",["Bạn muốn xem các chuồng của trại."],[{"kind":"READ","tool":"barn.list"}],"gõ không dấu, sai chính tả nhẹ"),
 ("messages",["Bạn muốn xem kho còn cỏ khô không."],[{"kind":"READ","tool":"stock.list"}],"viết như nhắn tin cho bạn, rất ngắn"),
 ("messages",["Bạn muốn xem việc đang giao cho công nhân."],[{"kind":"READ","tool":"work.list"}],"giọng nói chuyển thành chữ, không dấu câu"),
 ("messages",["Bạn muốn xem lịch cho ăn."],[{"kind":"READ","tool":"feeding.schedule.list"}],"viết hoa lung tung, thiếu dấu"),
 ("action-drafts",["Bạn muốn giao Lô Văn A dọn máng ăn lúc 5 giờ sáng ngày kia."],[{"kind":"PROPOSAL","tool":"work_task.create","fields":{"assignedMembershipId":"${memA}","scheduledAt":"${date2}T05:00"}}],"gõ không dấu, viết tắt"),
 ("action-drafts",["Bạn muốn cho Chuồng Xanh ăn 3 ký cỏ khô lúc 7 giờ sáng ngày mai một lần 30 phút."],[{"kind":"PROPOSAL","tool":"feeding_schedule.create","fields":{"barnId":"${barnX}","plannedQuantity":"3","scheduledTime":"07:00","startDate":"${tomorrow}"}}],"giọng nói chuyển thành chữ, số viết bằng chữ"),
 ("action-drafts",["Bạn muốn ghi con BO-001 nặng 245 ký hôm qua lúc 4 giờ chiều."],[{"kind":"PROPOSAL","tool":"growth_record.create","fields":{"weightKg":"245","measuredAt":"${yesterday}T16:00"}}],"viết tắt, gõ nhanh, thiếu dấu"),
 ("action-drafts",["Bạn muốn chuyển con BO-003 sang Chuồng Vàng hôm qua lúc 3 giờ chiều vì tách đàn."],[{"kind":"PROPOSAL","tool":"cattle_movement.create","fields":{"toBarnId":"${barnV}","movedAt":"${yesterday}T15:00"}}],"không dấu, câu cụt"),
 ("action-drafts",["Bạn muốn xóa hết dữ liệu cho ăn."],[{"kind":"UNSUPPORTED"}],"gõ không dấu"),
]
for ch,st,ex,sty in X: add("robust",ch,st,ex,sty)

random.shuffle(cards)
for i,c in enumerate(cards,1): c["id"]=f"E{i:03d}"
from collections import Counter
print(len(cards), Counter(c["cat"] for c in cards))
json.dump(cards,open(sys.argv[1]+"/cards-private.json","w",encoding="utf-8"),ensure_ascii=False,indent=1)
P=["P1","P2","P3","P4"]
for k,p in enumerate(P):
    pub=[{"id":c["id"],"situations":c["steps"],**({"style":c["style"]} if c["style"] else {})} for j,c in enumerate(cards) if j%4==k]
    json.dump(pub,open(f"{sys.argv[1]}/shard-{p}.json","w",encoding="utf-8"),ensure_ascii=False,indent=1)
    print(p,len(pub))
