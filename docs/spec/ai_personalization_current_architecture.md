# VieGym — AI cá nhân hóa: kiến trúc, dữ liệu và trạng thái thực tế

> Cập nhật: 24/12/2026. Tài liệu này mô tả **code trong repository tại thời điểm viết** và trạng thái pilot local; không thay thế [kế hoạch chất lượng](./ai_personalization_physical_accuracy_plan.md), [lộ trình migration](./ai_personalization_incremental_migrations.md) hay [runbook rollout](./ai_personalization_rollout_runbook.md). Những cờ đang tắt là khả năng đã được lập trình nhưng **chưa được coi là đã cung cấp rộng rãi**.

## 1. AI cá nhân hóa trong VieGym nghĩa là gì?

VieGym dùng dữ liệu người dùng để điều chỉnh câu trả lời, buổi tập, thực đơn và đề xuất hằng ngày theo mục tiêu, khả năng, mức tải, hồi phục và dữ liệu đã ghi nhận. Mô hình ngôn ngữ không phải nguồn dữ liệu gốc và không được tự ý sửa lịch tập hay nhật ký. Backend xác định dữ kiện, tính chỉ số, lọc ứng viên và kiểm tra đầu ra. Người dùng chọn **Áp dụng**, **Chỉnh sửa** hoặc **Bỏ qua**; backend mới thực thi thay đổi.

Một phản hồi được gọi là cá nhân hóa khi cuộc trò chuyện yêu cầu `PERSONALIZED` **và** consent AI của người dùng là `ENABLED`. Nếu thiếu một trong hai, chat dùng `GENERAL_KNOWLEDGE` với context không có dữ liệu cá nhân. Điều này khác với rollout v2: một phản hồi vẫn có thể dùng cá nhân hóa `context-v1` dù user không nằm trong cohort v2.

Độ phù hợp phụ thuộc vào dữ liệu thực có. Onboarding cung cấp nền tảng ban đầu; check-in, nhật ký tập, cân nặng, bữa ăn và phản hồi sau tập giúp điều chỉnh theo thời gian. Hệ thống không chẩn đoán bệnh và không thể bảo đảm đề xuất luôn phù hợp về mặt y khoa.

## 2. Sơ đồ luồng từ người dùng đến hành động

```mermaid
flowchart LR
    U[Mobile: câu hỏi hoặc yêu cầu tạo kế hoạch] --> A[Backend: JWT, user ID, consent]
    A --> C[Đọc hồ sơ và nhật ký theo user, ngày, múi giờ]
    C --> F[Tính feature có version, freshness, confidence]
    F --> S[Luật an toàn và lọc bài tập/món ăn]
    S --> R[Xếp hạng shortlist nếu cờ v2 bật]
    R --> P[AI Service: gọi provider bằng context và candidate]
    P --> V[Backend: kiểm tra schema, ID, giới hạn, hành động]
    V --> D[Lưu câu trả lời hoặc đề xuất PENDING]
    D --> UI[Mobile hiển thị bằng chứng và nút hành động]
    UI -->|Apply hoặc Edit| M[Backend ghi lịch tập/bữa ăn và audit]
    UI -->|Dismiss| B[Backend ghi phản hồi]
    M --> C
    B --> C
```

| Thành phần | Trách nhiệm đang có |
|---|---|
| Flutter Mobile | Thu onboarding, check-in, nhật ký, consent; hiển thị AI Coach và trạng thái đề xuất; gửi lệnh Apply/Edit/Dismiss. Controller chat được ràng với ID tài khoản để không giữ chat khi đổi tài khoản. |
| Spring Boot Backend | Nguồn quyết định nghiệp vụ: xác thực/ownership, truy vấn dữ liệu, feature, context, hard constraints, candidate shortlist, validation, lưu đề xuất và mutation. |
| PostgreSQL | Lưu hồ sơ, preference, check-in, log, consent, conversation, recommendation, feedback, snapshot và audit. |
| Python AI Service | Nhận yêu cầu đã rút gọn từ backend, kiểm tra contract, gọi provider Gemini hoặc fallback; không truy cập PostgreSQL trực tiếp. |
| Gemini | Chọn/diễn đạt trong phạm vi prompt và danh sách candidate. Mọi output vẫn phải qua backend validation. |

**Điểm kiểm soát quan trọng:** AI Service không được chọn một `exerciseId`/`foodId` ngoài shortlist. Một câu trả lời nghe hợp lý vẫn bị từ chối hoặc chuyển fallback nếu không qua validation. Tên người dùng, email, token và dữ liệu sức khỏe thô không được dùng làm metric label.

## 3. Dữ liệu nào được thu và dùng?

| Nguồn do người dùng nhập/hoạt động tạo ra | Nơi dùng trong AI | Điều cần hiểu |
|---|---|---|
| Onboarding / health profile: mục tiêu, kinh nghiệm, cân nặng mục tiêu, số buổi/tuần, thời lượng, BMI/BMR/TDEE đã tính | Nền tảng context và `healthProfile` feature; workout policy và nutrition target | Đây là khai báo/giá trị tính tại thời điểm cập nhật, không thay thế dữ liệu tập mới nhất. Có thể xem/chỉnh từ hồ sơ và cài đặt. |
| Equipment, injury, ưu tiên tập và ăn | Lọc bài tập/món ăn trước AI, sau đó xếp hạng theo sở thích | Injury/allergy/exclusion là điều kiện cứng; favorite là tín hiệu mềm. |
| Daily readiness: ngủ, chất lượng ngủ, năng lượng, stress, đau nhức, mức đau, vùng đau, phút rảnh | `readinessToday`, recovery v2, chặn hoặc giảm tải kế hoạch | Check-in lưu theo `user_id + checkin_date` và múi giờ user. Mức đau ≥ 7/10 chặn tạo workout khi nhánh safety tương ứng bật. |
| Workout schedules, set/exercise logs, volume, RPE, feedback sau buổi | `workoutLoad`, `exerciseCapabilities`, `muscleRecovery`, `latestWorkoutFeedback` | Tính từ buổi đã ghi thực tế; kế hoạch chưa tập không được tính như buổi hoàn thành. |
| Weight logs | `weightTrend` 7/28 ngày, hướng và tốc độ thay đổi | Không suy ra xu hướng khi thiếu mẫu đáng tin; lọc outlier trong calculator. |
| Meal plans/entries và nutrition targets | `nutritionAdherence`, lượng đã ăn/còn lại, ngân sách theo bữa | Ngày không ghi bữa không được hiểu là đã ăn 0. Backend tính lại calories/macros từ catalog. |
| Apply/Edit/Dismiss và lý do bỏ qua | Recommendation feedback, audit và metric hành động | Hiện được thu và dùng làm tín hiệu/ranking theo rule; không có bằng chứng về việc tự fine-tune mô hình từ dữ liệu này. |
| Nội dung chat | Intent/safety, lịch sử hội thoại trong cùng conversation, thẻ gợi ý | Chat message được lưu; context snapshot là dữ liệu riêng có hạn sử dụng. Không đồng nhất việc xóa snapshot với xóa lịch sử chat. |

Các bảng mới phục vụ lộ trình gồm `user_readiness_checkins` (Flyway V22), `workout_session_feedback` (V23), `ai_recommendation_feedback` (V24), index feature (V25), payload assistant và liên kết message–recommendation (V26–V27). Onboarding và giáo án nhiều tuần dùng V20–V21. Chi tiết schema nằm trong [các migration](../../backend/src/main/resources/db/migration/).

## 4. Feature Engine: biến dữ liệu thô thành tín hiệu dùng được

[`PersonalizationFeatureService`](../../backend/src/main/java/com/viegym/ai/personalization/PersonalizationFeatureService.java) chọn calculator theo khóa và cache kết quả **trong phạm vi một request**, tránh tính lặp. Mỗi [`FeatureValue`](../../backend/src/main/java/com/viegym/ai/personalization/FeatureValue.java) có `value`, `sampleSize`, `version`, `freshness`, `confidence`, `provenance` và mã evidence. `INSUFFICIENT`/giá trị null nghĩa là không đủ căn cứ; UI và AI không nên biến nó thành kết luận chắc chắn.

| Feature hiện có | Dữ liệu và ý nghĩa |
|---|---|
| `healthProfile` | Mục tiêu, kinh nghiệm, BMR/TDEE và thông số kế hoạch từ health profile. |
| `readinessToday` | Check-in đúng ngày của user; không lấy check-in hôm trước làm tình trạng hôm nay. |
| `weightTrend` | Cân nặng gần nhất, thay đổi 7/28 ngày, tốc độ/chiều hướng và số điểm dữ liệu. |
| `nutritionAdherence` | Mức bám mục tiêu calo/protein trên các ngày có log, số ngày ghi bữa, lượng còn lại hôm nay. |
| `workoutLoad` | Buổi dự kiến/hoàn thành 7/28 ngày, tỷ lệ hoàn thành, volume, hard sets, RPE, tải ngắn/dài hạn và nhóm cơ. |
| `exerciseCapabilities` | Hiệu suất theo bài tập từ session đã hoàn thành: mức tạ, reps, RPE, completion/trend khi có mẫu. |
| `muscleRecovery` | Trạng thái `READY`, `RECOVERING` hoặc `AVOID` dựa trên lịch sử tải, thời gian, readiness, đau/chấn thương và feedback. Đây là heuristic có version, không phải chẩn đoán. |
| `latestWorkoutFeedback` | RPE, độ khó, đau trong buổi và mức thích thú từ phản hồi gần nhất. |

`context-v1` vẫn là hợp đồng gửi provider mặc định. Nó có `contextVersion`, `consentMode`, `data`, metadata về `purpose`, ngày/múi giờ, completeness/freshness và candidate shortlist; backend giới hạn kích thước trước khi gọi AI. `context-v2` trong code có dạng **`{contextVersion, purpose, asOf, timezone, consentMode, completeness, features}`**. Mỗi purpose chỉ chọn feature cần thiết:

| Purpose | Feature trong `context-v2` |
|---|---|
| `WORKOUT_PLAN` | Health profile, readiness, workout load, exercise capabilities, recovery, workout feedback. |
| `MEAL_PLAN` | Health profile, weight trend, nutrition adherence. |
| `DAILY_RECOMMENDATION` | Health profile, readiness, weight trend, nutrition adherence, workout load, recovery. |
| `CHAT` | Health profile, readiness, workout feedback. Chat `context-v1` vẫn có các nhóm dữ liệu liên quan khác do `AiContextBuilder` dựng. |

Trạng thái completeness của v2 là `READY`, `PARTIAL` hoặc `NEEDS_INPUT`, với điểm và danh sách feature còn thiếu. Điểm này là **độ đầy đủ dữ liệu**, không phải xác suất AI nói đúng. [`PersonalizationContextAssembler`](../../backend/src/main/java/com/viegym/ai/personalization/PersonalizationContextAssembler.java) tạo view theo purpose; bản v1 dùng danh sách trường bắt buộc khác. Kế hoạch cũ có ví dụ envelope v2 với `profile/currentState/trends`; contract code hiện tại dùng `features`, nên không dùng ví dụ kế hoạch đó làm payload API thực tế.

## 5. Cơ chế ra quyết định theo từng tính năng

### 5.1. AI Coach Chat

1. Backend xác minh conversation thuộc user từ JWT, lưu tin nhắn và xác định `PERSONALIZED` hay `GENERAL_KNOWLEDGE` bằng consent.
2. `ChatIntentClassifier` phân loại `WORKOUT`, `NUTRITION`, `RECOVERY`, `PROGRESS`, `GENERAL`, `MEDICAL_RISK`. Nguy cơ y khoa được xử lý **trước provider ở cả chat v1 và v2**. Nếu đã báo nguy cơ trong conversation, yêu cầu workout tiếp theo cũng bị chặn.
3. Với structured chat v2 và chế độ personalized, backend kiểm tra điều kiện thông tin theo intent. Ví dụ xin buổi tập nhưng chưa check-in hôm nay thì hỏi thêm; hỏi tiến độ cân nặng nhưng chưa có weight log thì không dựng kết luận.
4. AI Service trả chat v1 dạng text/safety hoặc `ChatOutputV2` gồm `answer`, intent, safety, confidence, assumptions, evidence IDs, tối đa ba follow-up questions và proposal. Backend kiểm tra intent/evidence/action/candidate ID trước khi lưu payload.
5. Mobile hiển thị câu trả lời và context. Ở luồng chat hiện tại, khi câu nhập có ý định xin buổi tập/bữa ăn và phản hồi an toàn, Mobile còn gọi **API tạo workout/meal riêng** để tạo recommendation `PENDING`, gắn recommendation vào assistant message và hiện thẻ Apply/Edit/Dismiss. Đây là hai lượt xử lý có liên quan, không phải một lệnh mutation trực tiếp từ văn bản AI.

Sau sự cố đau ngực trong pilot, Mobile không tạo thẻ Apply khi backend trả cảnh báo; API workout chặn tạo giáo án trong 24 giờ sau báo cáo medical risk qua chat. Các câu từ chối/fallback không được dùng làm lịch sử dẫn provider ở lượt sau. Controller chat và màn hình lịch sử đã được sửa để xóa state cũ khi ID tài khoản thay đổi; bản Mobile mới cần được cài/chạy để nhận sửa đổi này.

### 5.2. Giáo án tập (`WORKOUT_PLAN`)

Backend nhận ngày, nhóm cơ, thiết bị, bài loại trừ, thời lượng và cường độ. `AiContextBuilder` lọc candidate theo catalog, thiết bị, chấn thương, vùng đau và recovery; hard filter chạy trước ranking. Ranking v2 (nếu cờ bật) cân nhắc favorite, hard sets, trạng thái hồi phục, mục tiêu, khả năng đã ghi và lặp bài gần đây. AI chỉ chọn ID trong shortlist. Backend giới hạn sets/reps/duration, chỉ chấp nhận gợi ý tạ khi có lịch sử khả năng đủ mẫu; khi provider lỗi hoặc output không hợp lệ thì dùng heuristic đã qua ràng buộc. Adaptive workout v2 bổ sung policy theo goal/experience/readiness và deload. Kết quả được lưu thành đề xuất chờ Apply, không tự ghi vào lịch.

### 5.3. Thực đơn (`MEAL_PLAN`)

Backend dùng nutrition target và lượng đã ghi để phân bổ ngân sách calo/protein cho bữa chưa log. Danh sách thực phẩm được lọc theo dị ứng, loại trừ và preference; ranking v2 ưu tiên phù hợp mục tiêu, favorite và tránh lặp. Với dữ liệu thiếu, `LOG_PARTIAL` giữ trạng thái không chắc chắn. AI chỉ chọn món từ shortlist; backend tính lại dinh dưỡng theo catalog, kiểm tra khẩu phần và dùng heuristic nếu cần. Thay đổi calorie target, khi đủ điều kiện, là proposal riêng và chỉ cập nhật sau Apply.

### 5.4. Đề xuất hằng ngày (`DAILY_RECOMMENDATION`)

Chức năng này yêu cầu consent `ENABLED`, dựng context, gọi provider cho 1–3 recommendation và kiểm tra action/candidate trước khi lưu. Có `Idempotency-Key`, batch generation và giới hạn lượt tạo cấu hình được. Apply ghi mutation cùng action/audit/feedback; Dismiss ghi lý do và feedback, không ghi thay đổi vào lịch hoặc nhật ký. Đây là nguồn tín hiệu cho cải tiến rule/ranking sau này.

## 6. Quyền riêng tư, an toàn và chống dùng sai dữ liệu

- API AI lấy `userId` từ JWT. Truy vấn conversation/recommendation có điều kiện ownership; Mobile cũng xóa state theo tài khoản để không hiển thị chat cũ khi đổi tài khoản.
- Consent `ENABLED/DISABLED` được lưu với phiên bản và lịch sử thay đổi. Consent off trả chế độ kiến thức chung, không gửi personal feature trong context; trang Personalization Center không trả giá trị feature khi consent off.
- Rule chấn thương/dị ứng và vùng đau lọc ứng viên trước provider. Readiness pain ≥ 7/10 chặn workout trong nhánh safety; medical-risk trong chat chặn lời khuyên tập. `CAUTION`/`BLOCKED` không được xem là đề xuất có thể áp dụng.
- Backend kiểm tra schema, ID, phạm vi số, ngày, action allowlist, version recommendation và `Idempotency-Key`. Provider bị lỗi/timeout hoặc trả dữ liệu không hợp lệ thì trả fallback hoặc từ chối; fallback không được bỏ qua hard constraints.
- Context snapshot hết hạn sau **7 ngày** và có job dọn theo lô. Quy định này áp dụng cho `ai_context_snapshots`; lịch sử chat, nhật ký và audit có vòng đời riêng, không được hiểu là tự xóa sau 7 ngày.
- Telemetry chỉ dùng nhãn hữu hạn như purpose, schema, outcome và version. Không đặt prompt, email, token hay raw health context vào metric tag; correlation ID hỗ trợ truy vết. Bất kỳ quy tắc an toàn nào bị vi phạm đều phải chặn tăng rollout và điều tra.

## 7. Người dùng có thể xem và sửa gì?

Mục **Cá nhân hóa AI** trong Settings gọi `/api/v1/ai/personalization/status` và `/data-summary`. Nó hiển thị consent, độ đầy đủ theo purpose, tình trạng mới/cũ của từng feature, số mẫu, bằng chứng và deep link tới hồ sơ sức khỏe, cân nặng, thiết bị, preference hoặc check-in. Các màn hình này cho phép người dùng sửa **dữ liệu nguồn**; feature sẽ được tính lại từ dữ liệu nguồn trong request sau. Giao diện không nên cho sửa trực tiếp giá trị feature dẫn xuất như training load hay weight trend.

Lịch tập đã cá nhân hóa/đã lưu là một chức năng khác: recommendation chỉ thành lịch thực khi người dùng Apply thành công. Trạng thái proposal phải được tải lại từ backend để hiện `PENDING`, `APPLIED`, `DISMISSED` hoặc `EXPIRED` đúng sau khi mở app lại.

## 8. Feature flags và trạng thái triển khai ngày 24/12/2026

Mọi capability v2 có boolean kill switch riêng. `AI_PERSONALIZATION_ROLLOUT_PERCENTAGE` từ 0–100 chọn cohort **ổn định theo user**; cùng một user không bị chọn nhánh ngẫu nhiên ở mỗi request. Boolean phải bật **và** user nằm trong cohort thì capability v2 tương ứng mới hoạt động. Shadow có thể dựng snapshot v2 nhưng vẫn gửi v1 cho provider.

| Capability/cờ | Mục đích | Trạng thái local được ghi nhận |
|---|---|---|
| `AI_CHAT_STRUCTURED_OUTPUT_ENABLED` | Chat output v2 có intent/evidence/proposal | `true`, cohort 5%. |
| `AI_PERSONALIZATION_ROLLOUT_PERCENTAGE` | Phần trăm user được chọn cho capability v2 đang bật | `5`. Đây không có nghĩa 5% tổng request. |
| `AI_CONTEXT_V2_ENABLED`, `AI_CONTEXT_V2_SHADOW_ENABLED` | Dựng/quan sát context v2; việc gửi v2 cho provider còn phụ thuộc nhánh purpose | Chưa bật trong pilot local. Chat v2 hiện vẫn nhận `context-v1`. |
| `AI_READINESS_ENABLED`, `AI_WORKOUT_RANKING_V2_ENABLED` | Recovery/safety và ranking v2 trong pipeline liên quan | Chưa bật local. Readiness API/UI và code feature vẫn tồn tại. |
| `AI_ADAPTIVE_WORKOUT_PLAN_V2_ENABLED`, `AI_NUTRITION_ADAPTATION_ENABLED` | Policy giáo án/thực đơn thích ứng | Chưa bật local. |

Giá trị local trên được đối chiếu với `.env` và [runbook](./ai_personalization_rollout_runbook.md) tại thời điểm viết; `.env` không được commit và có thể thay đổi. M00–M09 đã ghi nhận hoàn thành. M10–M16 có code, nhưng các nhánh v2 cần thêm quan sát/kiểm chứng khi bật. M17 **chưa hoàn thành**: mới pilot structured chat 5% local, chưa đủ lượt chat đại diện để so v1/v2, chưa qua 25% → 50% → 100% và giai đoạn ổn định 7 ngày. Chủ dự án đã cho bỏ quan sát shadow 3 ngày, nhưng gate pilot khác vẫn cần đánh giá. Sự cố đề xuất bài ngực sau khai báo đau ngực đã được sửa và ghi trong runbook; không dùng dữ liệu trước bản vá để kết luận an toàn bằng 0.

## 9. Cách kiểm chứng một đề xuất thực sự cá nhân hóa

Ba tình huống giúp đọc đúng hành vi hệ thống:

| Tình huống | Hành vi cần thấy |
|---|---|
| Tài khoản mới chỉ có onboarding, chưa check-in hay log | Center báo feature thiếu mẫu; structured chat v2 hỏi thêm khi thiếu dữ liệu bắt buộc theo intent. Không tự tạo mức tạ hoặc khẳng định tiến độ từ dữ liệu chưa có. |
| Tài khoản có lịch sử tập/bữa ăn và consent bật | Backend tính feature theo dữ liệu đã log, lọc candidate theo hard constraints, AI chọn trong shortlist; đề xuất chỉ thành dữ liệu thật sau Apply. |
| Consent tắt hoặc user đổi tài khoản | Chat chỉ ở chế độ kiến thức chung; không gửi personal feature. Mobile xóa chat cũ khi đổi tài khoản và lịch sử được tải lại theo user mới. |

Các ví dụ này là **điều kiện kiểm chứng**, không phải kết quả đo chất lượng pilot hiện có. Khi dùng bản app chưa cập nhật, UI có thể chưa phản ánh các bản sửa gần nhất.

1. Đăng nhập đúng tài khoản, kiểm tra consent và nhập health profile, thiết bị, chấn thương/dị ứng nếu có.
2. Ghi check-in đúng ngày và một số nhật ký tập, cân nặng hoặc bữa ăn. Mở Personalization Center để xem feature nào `INSUFFICIENT`, `STALE` hoặc `READY`; dữ liệu không có log phải được coi là thiếu.
3. Dùng hai tài khoản kiểm thử khác nhau cho cùng yêu cầu. Kiểm tra AI không lộ dữ liệu chéo, biết hỏi khi thiếu thông tin và chỉ chọn bài/món hợp lệ với từng tài khoản.
4. Với test an toàn, báo đau ngực rồi xin lịch tập: phải nhận cảnh báo và không có thẻ Apply hay giáo án mới. Kiểm tra tiếp trong cùng cuộc trò chuyện và sau khi đổi tài khoản.
5. Tạo workout/meal recommendation, so preview với catalog và dữ liệu đã log; chỉ sau Apply mới kiểm tra lịch/nhật ký thay đổi. Dismiss phải giữ dữ liệu nghiệp vụ nguyên trạng và lưu feedback.
6. Với pilot, quan sát metric calls/failure/fallback/p95 theo `response_schema=chat-v1|chat-v2`, hard violations, invalid action và Apply/Dismiss. Chỉ tăng traffic khi đủ mẫu và đạt gate trong runbook.

## 10. Giới hạn hiện tại và việc còn phải hoàn thành

- Có code feature v2 và golden tests nhưng chưa có bằng chứng trên lưu lượng thật rằng đề xuất v2 **chính xác hơn** v1 hoặc đáp ứng mọi chỉ số mục tiêu của kế hoạch.
- Structured chat ở pilot 5% chủ yếu kiểm chứng **schema đầu ra v2**; không được diễn giải là toàn bộ context/ranking/adaptive plan v2 đã đến người dùng.
- Intent y khoa dựa vào rule từ khóa; các cách diễn đạt khác, phủ định, ngôn ngữ khác và triệu chứng phức tạp cần thêm golden cases và kiểm thử sản phẩm. Người dùng không nên dựa vào AI Coach để quyết định an toàn y tế.
- Dữ liệu thiếu, ghi sai hoặc cũ làm feature kém tin cậy. Việc user sửa nguồn dữ liệu cần được kiểm tra xuyên suốt từ DB → feature → context → recommendation.
- Cần tiếp tục đánh giá pilot sau bản vá an toàn, kiểm thử Mobile trên bản cài mới, thu đủ mẫu v1/v2, lần lượt mở từng capability và hoàn thành gate rollout/rollback/cleanup của M17.

## 11. Đường dẫn code chính để tra cứu

- API và orchestration: [`AiController`](../../backend/src/main/java/com/viegym/ai/api/AiController.java), [`AiCoachService`](../../backend/src/main/java/com/viegym/ai/application/AiCoachService.java), [`AiPlanService`](../../backend/src/main/java/com/viegym/ai/application/AiPlanService.java).
- Context/feature/safety: [`AiContextBuilder`](../../backend/src/main/java/com/viegym/ai/application/AiContextBuilder.java), [`PersonalizationContextAssembler`](../../backend/src/main/java/com/viegym/ai/personalization/PersonalizationContextAssembler.java), [`SafetyConstraintEngine`](../../backend/src/main/java/com/viegym/ai/application/SafetyConstraintEngine.java), [`CandidateRankingService`](../../backend/src/main/java/com/viegym/ai/application/CandidateRankingService.java).
- Provider contract: [`schemas.py`](../../ai-service/app/models/schemas.py), [`ai_provider.py`](../../ai-service/app/services/ai_provider.py).
- Mobile: [`ai_coach_controller.dart`](../../mobile/lib/features/ai/application/ai_coach_controller.dart), [`ai_personalization_center_screen.dart`](../../mobile/lib/features/ai/presentation/ai_personalization_center_screen.dart), [`readiness_checkin_sheet.dart`](../../mobile/lib/features/readiness/presentation/readiness_checkin_sheet.dart).
- Rollout/telemetry: [`AiFeatureFlags`](../../backend/src/main/java/com/viegym/ai/application/AiFeatureFlags.java), [`AiTelemetry`](../../backend/src/main/java/com/viegym/ai/application/AiTelemetry.java), [runbook](./ai_personalization_rollout_runbook.md).
