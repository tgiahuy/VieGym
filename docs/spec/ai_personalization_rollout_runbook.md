# Runbook rollout AI cá nhân hoá v2

## Phạm vi

Runbook này áp dụng cho `context-v2`, readiness, structured chat, ranking workout,
adaptive workout và adaptive nutrition. Mọi flag mặc định `false`; không bật đồng thời
nhiều capability mới trong cùng một bước rollout.

## Kiểm tra trước rollout

- Backend integration tests, Flutter AI tests và AI Service tests phải xanh.
- Golden hard-constraint set phải có `0` lỗi candidate/action.
- Consent off không được tạo hoặc gửi personal feature.
- OpenAPI đã được xuất lại từ `/v3/api-docs` và qua no-diff gate.
- Có dashboard/alert cho provider failure, fallback và p95 latency.

## Thứ tự bật flag

1. `AI_CONTEXT_V2_ENABLED`
2. `AI_READINESS_ENABLED`
3. `AI_WORKOUT_RANKING_V2_ENABLED`
4. `AI_CHAT_STRUCTURED_OUTPUT_ENABLED`
5. `AI_ADAPTIVE_WORKOUT_PLAN_V2_ENABLED`
6. `AI_NUTRITION_ADAPTATION_ENABLED`

Mỗi bước phải qua đủ gate bên dưới trước khi bật flag tiếp theo. Khi hạ tầng chưa có
phân luồng theo replica, dùng `AI_PERSONALIZATION_ROLLOUT_PERCENTAGE` để chọn cohort
ổn định theo user; không chia ngẫu nhiên từng request vì một user có thể nhận hành vi
không nhất quán. Các giá trị rollout hợp lệ là `0..100`; cấu hình ngoài khoảng này làm
backend fail-fast khi khởi động.

Ví dụ pilot structured chat cho 5% user:

```dotenv
AI_CHAT_STRUCTURED_OUTPUT_ENABLED=true
AI_PERSONALIZATION_ROLLOUT_PERCENTAGE=5
```

Để rollback output v2 ngay nhưng vẫn giữ cấu hình flag để điều tra, đặt percentage về
`0`. Sau đó tắt boolean flag liên quan trong lần cập nhật cấu hình kế tiếp.

## Gate theo giai đoạn

| Giai đoạn | Traffic | Thời gian tối thiểu | Điều kiện đi tiếp |
|---|---:|---:|---|
| Shadow | 0% output v2 | 3 ngày | Không lỗi schema/privacy; context build ổn định |
| Pilot | 5% | 24 giờ | Hard violation = 0; failure/fallback không tăng quá 2 điểm % |
| Small | 25% | 48 giờ | p95 trong SLA; invalid candidate/action = 0 |
| Half | 50% | 72 giờ | Apply/Dismiss không regression bất thường; không incident safety |
| Full | 100% | 7 ngày | Toàn bộ gate ổn định; có biên bản chấp thuận cleanup |

Không tăng traffic nếu sample quá nhỏ để kết luận. Ghi lại thời điểm, flag, model,
prompt/context/rule version và người phê duyệt cho từng lần thay đổi.

### Pilot local ngày 24/12/2026

Chủ dự án yêu cầu bỏ qua đợt quan sát shadow 3 ngày. Đã triển khai image mới cho
stack `viegym` ở cổng 8080, cập nhật AI Service trước backend. Cấu hình local
lưu `AI_CHAT_STRUCTURED_OUTPUT_ENABLED=true` và
`AI_PERSONALIZATION_ROLLOUT_PERCENTAGE=5`. Các cờ v2 khác đang tắt. PostgreSQL
đã ở Flyway V27 trước khi cập nhật.

Readiness trả `UP`, Prometheus trả HTTP 200, Gemini `gemini-3.5-flash-lite` kết
nối được và lượt thử tổng hợp trả `chat-output-v2` thành công. Đây là kết quả
xác minh sau triển khai, còn điều kiện tăng tỷ lệ được đánh giá ở bước pilot.

Để rollback chat v2 bền vững, đặt `AI_CHAT_STRUCTURED_OUTPUT_ENABLED=false`
hoặc `AI_PERSONALIZATION_ROLLOUT_PERCENTAGE=0` trong cấu hình local rồi chạy
`docker compose -p viegym up -d --no-deps --no-build backend`. Hai image trước
pilot được giữ với tag `pre-m17-pilot` cho backend và AI Service.

### Theo dõi pilot chat trên local

```bash
docker compose -p viegym -f compose.yaml -f compose.ai-pilot.yaml up -d --no-deps ai-pilot-metrics
```

Prometheus tại `127.0.0.1:19090` thu metric AI mỗi 30 giây và lưu 7 ngày trong
volume riêng. Backend nhận cùng `context-v1` ở cả hai nhóm chat. Nhãn
`response_schema` tách `chat-v1` và `chat-v2` khi so sánh kết quả. Bộ đếm
fallback của chat được ghi tại backend sau khi xử lý phản hồi provider.

Đọc số lượt gọi theo nhánh và kết quả trong cửa sổ pilot:

```promql
sum by (response_schema, outcome) (
  increase(viegym_ai_provider_calls_total{request_type="CHAT",response_schema=~"chat-v[12]"}[24h])
)
```

Đối chiếu với số lượt fallback từ
`viegym_ai_fallbacks_total{request_type="CHAT"}` và quyết định rollout từ
`viegym_ai_rollout_decisions_total{capability="STRUCTURED_CHAT"}`. Cửa sổ chưa
có mẫu cho một nhánh chưa đủ để tính tỷ lệ lỗi hoặc độ trễ của nhánh đó.

```promql
histogram_quantile(0.95, sum by (le, response_schema) (
  rate(viegym_ai_provider_duration_seconds_bucket{request_type="CHAT",outcome="SUCCESS",response_schema=~"chat-v[12]"}[1h])
))
```

### Báo cáo an toàn ngày 24/12/2026

Người dùng báo chatbot tạo lịch gồm bài tập ngực sau khi nói đang đau ngực. Khi rà
soát, nhánh chat v1 chưa chặn `MEDICAL_RISK`; Mobile vẫn tự gọi API tạo giáo án sau
phản hồi chatbot và suy ra nhóm cơ `CHEST` từ chữ “ngực” trong triệu chứng. Đã sửa:
chặn y khoa trước provider cho cả chat v1/v2 và các lượt xin lịch tập tiếp theo trong
cùng cuộc trò chuyện; Mobile không tạo thẻ Apply sau cảnh báo và không coi mô tả đau
ngực là mục tiêu tập; API tạo giáo án chặn trong 24 giờ sau báo cáo nguy cơ qua chat.

Giữ pilot 5%; không dùng số liệu trước bản vá để kết luận hard violation bằng 0.
Đánh giá lại điều kiện 24 giờ và các chỉ số v1/v2 sau khi backend và bản Mobile mới
được sử dụng thực tế. Chưa có bằng chứng đủ mẫu để tăng tỷ lệ rollout.

### Thu số liệu shadow trên môi trường kiểm thử

```dotenv
AI_CONTEXT_V2_SHADOW_ENABLED=true
AI_PERSONALIZATION_ROLLOUT_PERCENTAGE=0
MANAGEMENT_WEB_EXPOSURE=health,info,prometheus
```

Chạy các luồng chat, đề xuất hằng ngày, tạo giáo án và thực đơn với tài khoản
kiểm thử có và không có consent. Dùng tài khoản có đủ dữ liệu và tài khoản có
nhật ký còn thiếu. Với consent bật, xác nhận bộ đếm dựng snapshot tăng và
request gọi provider chỉ có `context_version="context-v1"`. Với consent tắt,
xác nhận lượt chạy đó không dựng snapshot cá nhân.

Theo từng nhóm yêu cầu, lưu khoảng thời gian quan sát, tổng số lượt gọi provider,
số lỗi, số fallback, p95 và số lỗi dựng snapshot. Thiếu mẫu hoặc thiếu chuỗi số
liệu được ghi là chưa đủ bằng chứng. Dùng tập số liệu này làm baseline v1 cho
pilot. Khi cần dừng dựng snapshot, đặt `AI_CONTEXT_V2_SHADOW_ENABLED=false`.

### Kết quả diễn tập cục bộ

Stack Docker riêng dùng database mới và AI mock. Ba hồ sơ tổng hợp bao phủ đủ
dữ liệu, thiếu hồ sơ thể chất và consent tắt. Mỗi hồ sơ được kiểm tra qua chat,
đề xuất hằng ngày, giáo án và thực đơn. Hai hồ sơ đồng ý cá nhân hoá tạo tổng
cộng 8 snapshot v2. Hồ sơ consent tắt tạo 0 snapshot v2 và nhận
`AI_CONSENT_REQUIRED` khi yêu cầu đề xuất hằng ngày. Áp dụng giáo án và bỏ qua
đề xuất bữa ăn đều cập nhật đúng trạng thái.

Ở bước 5%, 5/100 tài khoản tổng hợp thuộc cohort v2. Kiểm thử API xác nhận
cohort chat ổn định qua nhiều lượt và cả hai phiên bản context tới AI Service
khi tạo giáo án hoặc thực đơn. Sau rollback về 0%, cả 11 lượt gọi provider
trong vòng kiểm tra đều thành công với `context-v1`. Các fallback giáo án và
thực đơn trong vòng này dùng hành vi chủ đích của AI mock.

Kết quả này xác minh luồng kỹ thuật. Gate shadow vẫn cần số liệu quan sát 3 ngày
với bản triển khai tương ứng và lưu lượng đại diện.

Kiểm tra Gemini bằng dữ liệu tổng hợp cho thấy AI Service local đang chạy
trả HTTP 422 với context v2. Trong image mới, chat v2 và thực đơn v1/v2
đều trả kết quả dùng được. Một lượt chat v1 nhận HTTP 504 từ Gemini và đi
qua fallback. Mỗi tổ hợp chỉ có một lượt, nên các quan sát này dùng để kiểm
tra tương thích thay vì tính p95 hoặc kết luận chuyển giai đoạn. Trước khi
bật v2 trên môi trường sử dụng thật, triển khai image AI Service có hỗ trợ
context v2 và kiểm lại hợp đồng giữa backend với AI Service.

## Metrics bắt buộc

- `viegym.ai.provider.calls` theo `request_type`, `outcome` và `context_version`.
  Phản hồi có cờ fallback được tính là lỗi provider, kể cả khi HTTP trả 200.
- `viegym.ai.provider.duration` p50/p95 theo `context_version`.
- `viegym.ai.rollout.decisions` theo `capability`, `version` và
  `configured_traffic`. Metric này đếm quyết định chọn nhánh xử lý. Tỷ lệ request có
  thể khác tỷ lệ user được cấu hình, vì mỗi user có tần suất sử dụng khác nhau.
- `viegym.ai.fallbacks` theo purpose.
- `viegym.ai.personalization.mode` để kiểm tra tỷ lệ GENERAL/PERSONALIZED.
- `viegym.ai.recommendation.actions` cho APPLY/DISMISS.
- `viegym.ai.context.shadow.bytes`, `viegym.ai.context.shadow.builds` và
  `viegym.ai.context.shadow.build.duration`, cùng `viegym.ai.context.shadow.failures`.
- `viegym.ai.candidate.ranking.overlap` và `viegym.ai.candidate.ranking.count`.

Trên môi trường kiểm thử nội bộ, đặt `MANAGEMENT_WEB_EXPOSURE=health,info,prometheus`
và cấu hình collector truy cập `backend:8080/actuator/prometheus` trong mạng riêng.
Nginx hiện chỉ chuyển các đường dẫn API và media đến backend hoặc storage.

Dùng truy vấn sau để lấy p95 của các lần gọi provider thành công theo loại yêu cầu
và phiên bản context thực sự gửi đi.

```promql
histogram_quantile(0.95, sum by (le, request_type, context_version) (
  rate(viegym_ai_provider_duration_seconds_bucket{outcome="SUCCESS"}[15m])
))
```

Trong shadow, cờ context có thể kích hoạt việc tạo snapshot v2 trong khi provider
vẫn nhận v1. Dùng `context_version` trên số liệu provider để kiểm chứng việc gửi
context và `viegym.ai.context.shadow.builds` để đếm lần dựng snapshot.

Hard violation, invalid candidate/action và missing-data disclosure được lấy từ golden
evaluation/validation audit; tuyệt đối không đưa raw prompt, health context, email hay
token vào metric label hoặc application log.

## Điều kiện rollback ngay

- Có candidate/action ngoài allowlist sau backend validation.
- Consent off vẫn xuất hiện personal feature hoặc câu trả lời nhắc dữ liệu cá nhân.
- Có đề xuất vi phạm pain/injury hard constraint.
- Provider failure hoặc fallback tăng hơn 5 điểm % so với baseline trong 15 phút.
- p95 vượt SLA trong 30 phút hoặc lỗi 5xx tăng liên tục.

## Cách rollback

1. Đặt flag capability vừa bật về `false`; giữ các flag trước đó nguyên trạng nếu chưa
   có bằng chứng chúng liên quan.
2. Redeploy/cập nhật cấu hình canary trước, xác nhận request mới quay lại v1/fallback.
3. Nếu vẫn lỗi, tắt lần lượt theo thứ tự ngược danh sách flag ở trên.
4. Không xóa dữ liệu, cột hay migration trong incident. Proposal chưa Apply không được
   tự động biến thành mutation.
5. Lưu correlation ID, version và metrics đã ẩn danh; không sao chép raw health context.
6. Mở incident review và thêm ca tái hiện vào golden fixture trước khi rollout lại.

## Cleanup sau ổn định

- Chỉ ngừng build `context-v1` sau ít nhất một release cycle ở 100% và đủ 7 ngày ổn định.
- Giữ kill switch thêm ít nhất một release cycle.
- Xóa code path cũ trong PR riêng; không gộp với schema/data deletion.
- Mọi thay đổi prompt/model/rules/context phải chạy lại toàn bộ golden set trong CI.
