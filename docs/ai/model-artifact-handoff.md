# Model scope — bàn giao artifact riêng

## Phiên bản

Run `run-20261008T062928522166Z`; EfficientNet-B0, best epoch 7, input 224 × 224.
Model version `scope-gate-recovery-development-efficientnet-b0`.
Manifest SHA256 `5b7a6cbabdd986172a203041637dc9aea00eb8485c34367cce53acb62d80110b`.
Scope gate chạy trước classifier bệnh, không thay trọng số bệnh hiện có.

Người triển khai nhận cả ba file qua kênh private được thống nhất. Chưa có URL
artifact registry được cấu hình; không tự upload ra bên ngoài. Repo không chứa
trọng số scope/dataset. Không format lại JSON hoặc trộn file giữa các run.

| File | SHA256 |
| --- | --- |
| `scope-gate.onnx` | `6ab6177d2cece3c21806f04cc31f0e983a446f8a638807dd5467e1e86d52cdb3` |
| `scope-gate.metadata.json` | `a6437ff7d404a4b638c0cc941829416f2ea20cfd77d02a37e6920e2ae559646f` |
| `scope-gate.policy.json` | `7fd08dc18d78b5b7515793f46b5d3073acb852dea0fce90eebe2323babc80cff` |

## Chuẩn bị máy dev

Từ root repo, giải nén ba file trực tiếp vào
`tmp/scope-gate-recovery-runtime-candidate-20261008/` (không thêm tầng thư mục).
Đây là đường dẫn ignored được override mount read-only.

```powershell
$scopeDir = Join-Path (Get-Location) 'tmp/scope-gate-recovery-runtime-candidate-20261008'
$scopeHashes = @{
    'scope-gate.onnx' = '6ab6177d2cece3c21806f04cc31f0e983a446f8a638807dd5467e1e86d52cdb3'
    'scope-gate.metadata.json' = 'a6437ff7d404a4b638c0cc941829416f2ea20cfd77d02a37e6920e2ae559646f'
    'scope-gate.policy.json' = '7fd08dc18d78b5b7515793f46b5d3073acb852dea0fce90eebe2323babc80cff'
}
foreach ($scopeFile in $scopeHashes.Keys) {
    $scopePath = Join-Path $scopeDir $scopeFile
    if (!(Test-Path -LiteralPath $scopePath -PathType Leaf)) { throw "Missing artifact: $scopeFile" }
    if ((Get-FileHash -LiteralPath $scopePath -Algorithm SHA256).Hash -ne $scopeHashes[$scopeFile]) {
        throw "Artifact hash mismatch: $scopeFile"
    }
}
```

`infrastructure/docker/docker-compose.ai-scope-candidate.yml` dùng sau compose
dev và disease candidate, giữ scope OFF/core require-input-gate false.
`docker-compose.ai-scope-enforce.dev.yml` là opt-in dev riêng, phải đồng bộ
AI ENFORCE/core require-input-gate. Đọc [scope handoff](../api/vision-input-scope-gate-handoff.md)
trước khi bật. Image core tag local trong override phải có hoặc được build trên
máy nhận. Pull Git không tự phân phối image hay artifact.
Override ENFORCE dev đang tạm tắt attachments, không dùng như recipe production.

## Giới hạn

Policy có `meets_release_criteria=false`: kết quả development không cấp quyền
production. Validation nhận 58/59 IN, nhận nhầm 1/50 OUT; test lịch sử nhận
39/40 IN, nhận nhầm 1/40 OUT. Test đã xem qua nhiều vòng, mẫu cận da nhỏ;
không gọi đây là fresh holdout, nghiệm thu độc lập ≥95% hoặc độ chính xác lâm sàng.

FE gọi Core/Gateway API; không cần dataset/notebook để chạy UI. Cần kiểm ba
nhánh ACCEPTED/OUT_OF_SCOPE/UNCERTAIN, cảnh báo, replay và ảnh private cùng
backend đúng cấu hình. Confidence bệnh không phải xác suất lâm sàng.
