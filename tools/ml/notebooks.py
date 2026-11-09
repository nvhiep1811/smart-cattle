"""Build self-contained Colab notebooks from the tested shared protocol.

Print JSON (or an apply_patch add-file patch); this script never writes notebooks.
"""
import json
from pathlib import Path
import sys

PRECHECK = '''import importlib.util
import platform
import subprocess
import sys

# Keep Colab's matching torch/torchvision GPU pair; do not upgrade it blindly.
for module in ('torch', 'torchvision'):
    if importlib.util.find_spec(module) is None:
        raise RuntimeError('Install a matching torch/torchvision pair from pytorch.org first')
packages = {
    'imagehash': 'ImageHash>=4.3,<5', 'sklearn': 'scikit-learn>=1.4,<2',
    'matplotlib': 'matplotlib>=3.8,<4', 'onnx': 'onnx>=1.16,<2',
    'onnxruntime': 'onnxruntime>=1.18,<2',
}
missing = [package for module, package in packages.items() if importlib.util.find_spec(module) is None]
if missing:
    subprocess.check_call([sys.executable, '-m', 'pip', 'install', *missing])
import torch, torchvision, onnx, onnxruntime
print('Python', platform.python_version(), 'Torch', torch.__version__, 'Vision', torchvision.__version__)
print('Device:', 'CUDA' if torch.cuda.is_available() else 'CPU')
print('ONNX', onnx.__version__, 'ORT', onnxruntime.__version__)
'''


def notebook(cells):
    result = []
    for index, (kind, source) in enumerate(cells):
        cell = {'cell_type': kind, 'id': f'cattle-v4-{index}', 'metadata': {},
                'source': source.splitlines(keepends=True)}
        if kind == 'code':
            cell.update(execution_count=None, outputs=[])
        if source.startswith('"""Shared, embeddable'):
            cell['metadata'] = {'jupyter': {'source_hidden': True}, 'tags': ['shared-protocol']}
        result.append(cell)
    return {'cells': result, 'metadata': {'kernelspec': {'display_name': 'Python 3',
             'language': 'python', 'name': 'python3'}, 'language_info': {'name': 'python'},
             'smartcattle': {'protocol': 'v4', 'generated_by': 'tools/ml/notebooks.py',
                            'outputs': 'cleared; historical v3.5 results are NOT this run'}},
            'nbformat': 4, 'nbformat_minor': 5}


def final_notebook(shared):
    return notebook([
        ('markdown', '''# SmartCattle — dữ liệu, train, đánh giá và xuất model (v4)

Mục tiêu **sàng lọc LSD**, không chứng minh bò khỏe mạnh. Giữ 5 CNN trong benchmark;
không mặc định EfficientNet thắng. Notebook tự chứa protocol chung đã được kiểm thử.

**Thứ tự:** nạp split nghiên cứu đã khóa → chạy notebook benchmark →
quay lại chọn kiến trúc từ winner.json → train → đánh giá cố định → export candidate.
Chỉ audit/review/khóa lại ở thư mục mới khi có thay đổi dữ liệu hoặc bằng chứng nhãn.
Không cần chạy reinforcement learning; không tự thêm Mixup/CutMix nếu chưa có bằng chứng.
Không thay model đang triển khai bằng file mới chỉ vì notebook chạy thành công.
'''),
        ('markdown', '## 1. Runtime và dependency\nChọn GPU trên Colab. Không nâng torch/torchvision riêng lẻ. Phiên bản thực được ghi vào artifact.'),
        ('code', PRECHECK),
        ('markdown', '## 2. Protocol dùng chung\nCell dài này được sinh từ `tools/ml/cattle_pipeline.py`; không sửa riêng một bản để tránh benchmark/train lệch nhau.'),
        ('code', shared),
        ('markdown', '''## 3. Cấu hình

Giải nén bundle `cattle-research-v2-20261004.zip` vào `/content/` hoặc chỉnh CURATION_ROOT.
Chỉ dùng `screened_pool/`: **1.846 ảnh (1.111 healthy, 735 LSD)** sau review đã duyệt.
178 ảnh mới đã cách ly; toàn bộ 344 ảnh cách ly và 308 ảnh loại không dùng trong bất kỳ split nào.
Giữ `screened_manifest.csv` ở cạnh pool. Không dùng `quarantine/`, không tải lại raw Kaggle
thay cho bản curated. Dùng thư mục audit mới khi thay dataset/review/protocol.
Pin xác định phạm vi được duyệt, không xác minh nhãn bệnh. Nhóm nguồn vẫn là bằng chứng tạm thời.
Bundle nghiên cứu bổ sung `research_split-v1/` đã khóa; không ghi lại bản curation v2 gốc.
'''),
        ('code', '''from datetime import datetime, timezone

CURATION_ROOT = Path('/content/cattle-curated-v2-20261004')
DATASET_ROOT = CURATION_ROOT/'screened_pool'
CURATED_MANIFEST = CURATION_ROOT/'screened_manifest.csv'
CURATED_MANIFEST_SHA256 = '757a2ff0b673c62b3f6123ffc5636fc1c4a1e41a8b72e7521211d5492274af65'
APPROVED_POOL_COUNT = 1846
AUDIT_DIR = CURATION_ROOT/'research_split-v1'
BENCHMARK_DIR = Path('/content/smartcattle_ml/benchmark-v4-curated-v2-research-v1')
RUN_DIR = Path('/content/smartcattle_ml') / ('final-' + datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ'))
MODEL_VERSION = '1.1.0-candidate'
FINAL_SEED = 42  # Prespecified; do not search for the best seed on test.
WORKERS = 0 if platform.system() == 'Windows' else 2
print('Run directory:', RUN_DIR)
'''),
        ('code', '''curated_pool = read_curated_pool(DATASET_ROOT, CURATED_MANIFEST,
    expected_sha256=CURATED_MANIFEST_SHA256, expected_count=APPROVED_POOL_COUNT)
print('Approved screened pool:', curated_pool['binding'])
print('Research source labels accepted separately; this is NOT clinical verification. No training started.')
'''),
        ('markdown', '''## 4. Nhãn nghiên cứu và audit — không có global `CONFIRMED=True`

SHA256, pHash và chất lượng ảnh chỉ tìm **ứng viên cần kiểm tra**, không xác minh bệnh,
không phát hiện hết hoạt họa/ảnh sai đối tượng. Duyệt **mọi ảnh**, cả ảnh không có flag.
`review_decisions.csv` dùng ID ổn định + snapshot, không dùng dãy số trang/ảnh.

Split bàn giao dùng nhãn Kaggle được duyệt cho nghiên cứu, **không xác nhận thú y**.
Mỗi KEEP có `accepted_label` (0 healthy, 1 LSD), `label_basis=DATASET_SOURCE_WEAK_LABEL`,
`clinical_label_verified=NO`, `label_evidence`, `reason`, `reviewer` gắn snapshot.
Không đổi nhãn nguồn hoặc khai clinical YES trong nhánh weak-label.
Chỉ `EXPERT_CONFIRMED` có bằng chứng/reviewer phù hợp mới được sửa nhãn và ghi YES;
code kiểm tra khai báo, không tự xác minh chuyên môn của người review. Không dùng `verified_label` cũ.
Ảnh còn mâu thuẫn đã cách ly; chấp nhận nhãn nguồn không chứng minh những ảnh còn lại đều đúng bệnh.
Nhóm nguồn curated được nhập tự động và giữ trong `curation_source_group` bất biến.
Điền thêm source_group/cow_id/farm_id/capture_id nếu biết; chúng chỉ bổ sung liên kết,
không xóa liên kết curated kể cả khi source_group trong review bị để trống.
Không bịa provenance còn thiếu. Duyệt pool 1.846 ảnh không tự đổi nhãn bệnh thành verified.
Đọc ảnh gốc khi contact sheet không đủ rõ; nhãn bệnh nên có thú y xác nhận.
Ảnh lỗi đọc ghi audit riêng. Có lock thì nạp lại, không audit/ghi lại quyết định đã khóa.
'''),
        ('code', '''if (AUDIT_DIR/'dataset_lock.json').exists():
    rows, lock = load_locked_dataset(DATASET_ROOT, AUDIT_DIR, curated_pool=curated_pool)
    print('Loaded frozen research split:', lock['manifest_hash'], lock['label_counts'])
else:
    audit_rows = audit_dataset(DATASET_ROOT, AUDIT_DIR, phash_distance=4, curated_pool=curated_pool)
    contact_sheets(DATASET_ROOT, audit_rows, AUDIT_DIR/'contact_sheets')
    print('No approved lock: complete per-image acceptance before freezing; no automatic KEEP.')
print('Review file:', AUDIT_DIR/'review_decisions.csv')
print('Near duplicate pairs:', AUDIT_DIR/'near_pairs.json')
'''),
        ('markdown', '''## 5. Khóa dataset và split

Cell này cố ý **dừng** nếu còn PENDING, thiếu cơ sở nhãn/chấp nhận nghiên cứu hoặc ảnh thay đổi.
Nạp split bàn giao nguyên vẹn; không chia lại hoặc nâng weak-label thành xác nhận lâm sàng.
Liên kết duplicate **không phân biệt nhãn**; cùng bò/trại/nguồn đã biết cùng group.
Ảnh byte-identical khác nhãn sau review bị chặn. Giữ một bản khi cùng bytes/cùng nhãn.
Split khoảng 70/15/15 theo group; chọn split chỉ theo cân bằng nhãn/kích thước, không theo model score.
Manifest có đường dẫn tương đối nên chuyển máy được. Kiểm tra hash/group độc lập không thay thế provenance thực.
'''),
        ('code', '''curated_pool = read_curated_pool(DATASET_ROOT, CURATED_MANIFEST,
    expected_sha256=CURATED_MANIFEST_SHA256, expected_count=APPROVED_POOL_COUNT)
if not (AUDIT_DIR/'dataset_lock.json').exists():
    frozen_rows = freeze_dataset(DATASET_ROOT, AUDIT_DIR, seed=42, curated_pool=curated_pool)
rows, lock = load_locked_dataset(DATASET_ROOT, AUDIT_DIR, curated_pool=curated_pool)
for role in ('train', 'val', 'test'):
    print(role, {label: sum(r['split']==role and r['label']==label for r in rows) for label in (0, 1)})
print('Dataset lock:', lock)
'''),
        ('markdown', '''## 6. Chạy benchmark trước khi train chính

Mở `SmartCattle_ModelBenchmark_5Models.ipynb`, dùng cùng DATASET_ROOT/AUDIT_DIR/BENCHMARK_DIR.
3 seed × 5 epoch là screening; top 2 được xác nhận bằng lịch train đầy đủ, cùng augmentation,
BN/dropout, optimizer và chính sách threshold/checkpoint. Không dùng test để chọn kiến trúc.
Quay lại cell dưới sau khi có winner.json. Nếu kết quả không ổn, giữ candidate, điều tra dữ liệu;
không sửa tiêu chí để bảo vệ một kiến trúc thích sẵn.
'''),
        ('code', '''winner = json.loads((BENCHMARK_DIR/'winner.json').read_text(encoding='utf-8'))
if winner['manifest_hash'] != lock['manifest_hash'] or winner['protocol_hash'] != lock['protocol_hash']:
    raise RuntimeError('Benchmark belongs to a different dataset/protocol')
architecture = winner['architecture']
print('Selected architecture:', architecture, '\\nConfirmation report:', winner['report'])
'''),
        ('markdown', '''## 7. Train chính — chọn checkpoint và threshold cùng lúc trên validation

Freeze backbone → train head (dropout hoạt động) → fine-tune từ checkpoint head tốt nhất,
BN cố định. AdamW, LR backbone thấp hơn head, early stopping. Mỗi checkpoint được đánh giá
với threshold của chính nó theo recall ≥ 0.95 rồi macro-F1/specificity/recall.
Không ghi đè kết quả bằng stage 1 một cách vô điều kiện. Threshold khảo sát các score boundary,
không giới hạn vào 0.05–0.95. Đạt recall trên validation **không bảo đảm** recall thực tế.
Việc chọn nhiều epoch/threshold trên cùng val tạo selection optimism; cần holdout nguồn mới.
'''),
        ('code', '''model, selected = train_candidate(rows, architecture, FINAL_SEED, RUN_DIR, workers=WORKERS)
print('Best checkpoint:', selected)
write_json(RUN_DIR/'dataset_lock.json', lock)
write_json(RUN_DIR/'latency_torch_cpu.json', cpu_latency(model))
'''),
        ('code', '''import matplotlib.pyplot as plt
history = read_csv(RUN_DIR/'history.csv')
fig, axes = plt.subplots(1, 2, figsize=(11, 3))
axes[0].plot([float(r['train_loss']) for r in history]); axes[0].set_title('Training loss')
axes[1].plot([float(r['f1_macro']) for r in history], label='macro-F1')
axes[1].plot([float(r['recall_lsd']) for r in history], label='LSD recall')
axes[1].legend(); axes[1].set_title('Validation — threshold selected per checkpoint')
plt.show()
'''),
        ('markdown', '''## 8. Đánh giá cố định — test cũ đã được nhìn thấy

Dataset/test trước đã được dùng khi phát triển. Chia lại cùng nguồn **không biến nó thành test mới độc lập**.
Bản v4 đánh dấu báo cáo này là development evaluation. Không tune model/threshold sau khi xem test.
Ghi confusion matrix, ROC-AUC, PR-AUC/AP, Brier, ECE và CI bootstrap theo group.
CI có điều kiện trên dataset hiện tại, không bao trùm sai nhãn, dataset shift hoặc lựa chọn model.
Đánh giá độc lập cuối cùng cần ảnh mới khác bò/trại/nguồn, review nhãn và khóa trước khi mở score.
'''),
        ('code', '''evaluation = evaluate_fixed_checkpoint(model, rows, selected, RUN_DIR)
evaluation['test_status'] = lock['test_status']
write_json(RUN_DIR/'test_report.json', evaluation)
print(json.dumps(evaluation, ensure_ascii=False, indent=2))
errors = [r for r in read_csv(RUN_DIR/'test_predictions.csv') if r['error']=='True']
if errors:
    contact_sheets(DATASET_ROOT, errors, RUN_DIR/'error_contact_sheets')
print('Errors:', len(errors), '; review original photos, do not relabel only because the model disagreed.')
'''),
        ('markdown', '''## 9. Challenge set / hiệu lực lâm sàng — việc cần dữ liệu thực

Thu thập riêng ảnh bệnh khác (FMD, viêm da...), ảnh không phải bò, hoạt họa, ảnh mờ và các trại mới.
Không gán OTHER thành HEALTHY để tính binary accuracy. Lưu nguồn, nhãn thú y, ngày chụp và kết quả từng ảnh.
`validate_external_holdout(rows, external_rows)` kiểm tra hash/group/source/pHash trùng trước khi đánh giá;
không chứng minh được provenance không được cung cấp. So sánh ở **threshold đã khóa**, không chọn lại.
Không bật OOD rejection chỉ từ confidence: mô hình có thể rất tự tin với ảnh sai đối tượng.
Softmax chưa được calibration; Brier/ECE chỉ là kiểm tra. Temperature scaling cần tập calibration
không trùng test, đủ group và một lượt đánh giá độc lập khác; chưa tự thêm khi không có dữ liệu.
Grad-CAM chỉ giải thích vùng ảnh, không xác minh bệnh/nhãn. Nếu sử dụng, overlay trên crop đã đưa vào model,
không kéo heatmap crop lên toàn ảnh gốc rồi coi như tọa độ đúng.
'''),
        ('markdown', '''## 10. Export candidate và parity đầu-cuối

Xuất state_dict + JSON + ONNX raw logits. So sánh byte ảnh → EXIF → tensor → logits → label,
cho JPEG/PNG, ảnh kích thước lẻ, EXIF và **toàn bộ validation**, không dùng 8 tensor test làm bằng chứng duy nhất.
ONNX dùng CPU 1 thread giống mặc định service; latency forward không phải latency API/Docker.
File mới luôn mang trạng thái CANDIDATE. Không ghi đè artifact 1.0.0 trong service.
Contract runtime vẫn là predicted_label/confidence/model_version; chưa có low_confidence/OOD field.
Không coi dữ liệu export metadata là API đã triển khai. HEALTHY nghĩa là không bị phân loại LSD.
'''),
        ('code', '''metadata = export_candidate(model, selected, rows, lock, RUN_DIR, MODEL_VERSION, evaluation)
print('Export:', RUN_DIR)
print('Status:', metadata['release_status'])
print('ONNX SHA256:', metadata['provenance']['onnx_sha256'])
'''),
        ('markdown', '''## 11. Gói artifact và checklist

Chỉ promote sau review dữ liệu, confirmation benchmark, holdout nguồn mới, kiểm tra challenge set,
parity service với ảnh thực và hiệu năng trên máy triển khai. Không thể hoàn tất các việc này chỉ bằng notebook.
Giữ manifest/review, dataset lock, weights/framework, lịch sử train, threshold, metrics/CI, parity và SHA256.
Không nén toàn dataset hoặc upload Drive tự động. Tải bundle khi cần.
'''),
        ('code', '''import shutil
bundle = shutil.make_archive(str(RUN_DIR), 'zip', root_dir=RUN_DIR)
print('Artifact bundle:', bundle)
DOWNLOAD_BUNDLE = False
if DOWNLOAD_BUNDLE:
    from google.colab import files
    files.download(bundle)
'''),
    ])


def benchmark_notebook(shared):
    return notebook([
        ('markdown', '''# SmartCattle — benchmark 5 CNN (v4)

ResNet18, EfficientNet-B0, MobileNet-V3-Large, DenseNet-121, ConvNeXt-Tiny là bộ so sánh đủ đa dạng.
Không thêm model chỉ để tăng số lượng. EfficientNet chỉ được chọn nếu confirmation thực sự hỗ trợ.
Không có kết quả v4 trước khi notebook này được chạy; outputs cũ đã được xóa để tránh hiểu nhầm.
'''),
        ('code', PRECHECK),
        ('markdown', '## Protocol chung\nGiống hệt notebook train; cell này được sinh từ helper đã kiểm thử.'),
        ('code', shared),
        ('code', '''CURATION_ROOT = Path('/content/cattle-curated-v2-20261004')
DATASET_ROOT = CURATION_ROOT/'screened_pool'
CURATED_MANIFEST = CURATION_ROOT/'screened_manifest.csv'
CURATED_MANIFEST_SHA256 = '757a2ff0b673c62b3f6123ffc5636fc1c4a1e41a8b72e7521211d5492274af65'
APPROVED_POOL_COUNT = 1846
AUDIT_DIR = CURATION_ROOT/'research_split-v1'
BENCHMARK_DIR = Path('/content/smartcattle_ml/benchmark-v4-curated-v2-research-v1')
SEEDS = (100, 101, 102)
WORKERS = 0 if platform.system() == 'Windows' else 2
curated_pool = read_curated_pool(DATASET_ROOT, CURATED_MANIFEST,
    expected_sha256=CURATED_MANIFEST_SHA256, expected_count=APPROVED_POOL_COUNT)
rows, lock = load_locked_dataset(DATASET_ROOT, AUDIT_DIR, curated_pool=curated_pool)
print('Dataset:', lock['manifest_hash'], 'Protocol:', lock['protocol_hash'])
'''),
        ('markdown', '''## Fairness và giới hạn

Cùng pool 1.846 ảnh sau review đã duyệt và split cố định từ notebook FINAL. Không audit/chia lại ở đây.
Giữ screened_manifest.csv và pin chung; lock cũ không mang binding curated bị từ chối.
Ảnh cách ly/loại không được dùng. Không xem nhãn folder Kaggle là xác minh lâm sàng.
Nhãn nguồn được chấp nhận cho nghiên cứu (`DATASET_SOURCE_WEAK_LABEL`, clinical NO).
Test đã được xem trước: chỉ đánh giá development, không coi là holdout lâm sàng độc lập.
Cùng preprocessing 224 và augmentation, seed, batch, head/fine LR, freeze BN.
Pin explicit pretrained weights; common BILINEAR resize256/crop224 là điều kiện triển khai chung,
không phải recipe tối ưu riêng cho từng model. Ghi weights và phiên bản trong kết quả.
Head dropout vẫn ở train; backbone eval khi frozen. MobileNet train classifier gồm MLP pretrained,
không giả định mọi classifier có cấu trúc giống nhau.

3 seed × (2 head + 3 fine epoch) chỉ **screening**. Top 2 chạy (3 head + tối đa12 fine), early stopping4.
Checkpoint/threshold cùng chính sách recall≥0.95 → macro-F1 → specificity → recall, chỉ validation.
Winner theo mean val macro-F1; recall/SD/parameter là tie-break, không cố bảo vệ EfficientNet.
Đo biến thiên seed không chứng minh tổng quát hóa sang bò/trại mới; cần external grouped holdout.
Thư mục benchmark phải mới để không ghi đè thí nghiệm. Không đọc ảnh test khi chọn model.
'''),
        ('code', '''winner = run_benchmark(rows, lock, BENCHMARK_DIR, seeds=SEEDS, workers=WORKERS)
print(json.dumps(winner, ensure_ascii=False, indent=2))
'''),
        ('code', '''import matplotlib.pyplot as plt
report = winner['report']
names = [row['architecture'] for row in report]
fig, axis = plt.subplots(figsize=(9, 3))
axis.bar(names, [row['f1_mean'] for row in report], yerr=[row['f1_std'] for row in report], capsize=5)
axis.set_ylabel('Validation macro-F1 (mean ± training-seed SD)')
axis.tick_params(axis='x', rotation=15)
plt.show()
print('Winner file:', BENCHMARK_DIR/'winner.json')
'''),
        ('markdown', '''## Tiếp tục

Quay lại `SkinDiseaseDiagnosis_FINAL.ipynb` cell chọn kiến trúc. Train với seed42 đã định trước,
không chọn seed/architecture bằng test. Nếu hai model sát nhau, báo cáo chênh lệch và giới hạn dữ liệu,
không dùng latency từ máy khác để tuyên bố tốc độ production. Artifact vẫn là candidate đến khi
dữ liệu/holdout/challenge set và service integration được kiểm chứng.
'''),
    ])


if __name__ == '__main__':
    source = (Path(__file__).parent/'cattle_pipeline.py').read_text(encoding='utf-8')
    name = sys.argv[1]
    builders = {'SkinDiseaseDiagnosis_FINAL.ipynb': final_notebook,
                'SmartCattle_ModelBenchmark_5Models.ipynb': benchmark_notebook}
    rendered = json.dumps(builders[name](source), ensure_ascii=False, indent=2) + '\n'
    if '--patch' in sys.argv:
        print('*** Begin Patch\n*** Add File: tools/ml/notebooks/' + name)
        print('\n'.join('+' + line for line in rendered.splitlines()))
        print('*** End Patch')
    else:
        print(rendered, end='')
