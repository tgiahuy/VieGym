# VieGym — Lộ trình migration nhỏ cho AI cá nhân hóa

> **Nguồn:** [Kế hoạch AI cá nhân hóa theo thể trạng](./ai_personalization_physical_accuracy_plan.md)  
> **Phiên bản:** 1.0  
> **Ngày:** 2026-12-23  
> **Mục tiêu:** Chia kế hoạch tổng thể thành các thay đổi nhỏ, deploy được độc lập, có kiểm thử và rollback.

---

## 1. Cách sử dụng tài liệu

Trong tài liệu này, “migration” là một lát cắt chức năng có thể hoàn thành trong một PR nhỏ. Một migration có thể gồm:

- migration PostgreSQL bằng Flyway;
- thay đổi Backend;
- thay đổi AI Service;
- thay đổi Flutter Mobile;
- test và telemetry tương ứng.

Không nên gộp nhiều migration thành một lần triển khai. Thứ tự ưu tiên:

```text
Dữ liệu đúng
  → Feature đúng
    → Context đúng
      → AI output có cấu trúc
        → UI áp dụng được
          → Feedback và tối ưu
```

Quy tắc triển khai:

1. Migration database luôn backward-compatible.
2. Thêm cột/bảng trước, đọc/ghi sau, cleanup cuối cùng.
3. Tính năng mới mặc định tắt bằng feature flag cho đến khi test đạt.
4. Không thay `context-v1` trực tiếp; chạy `context-v2` shadow trước.
5. Không thay response API bắt buộc trong một lần; thêm field optional trước.
6. Mỗi migration phải có unit test, integration test và acceptance check.
7. Số Flyway dưới đây giả định schema hiện tại dừng ở `V21`; cần kiểm tra lại trước khi tạo file thật.

---

## 2. Tổng quan thứ tự migration

| ID | Migration | Kết quả chính | Phụ thuộc | Ước lượng |
|---|---|---|---|---:|
| M00 | Baseline và feature flags | Đo được chất lượng hiện tại | Không | 1–2 ngày |
| M01 | Context metadata v1.1 | Có freshness, provenance, completeness | M00 | 2 ngày |
| M02 | Readiness database | Lưu trạng thái thể chất trong ngày | M00 | 1–2 ngày |
| M03 | Readiness API và Mobile | Người dùng check-in được | M02 | 2–3 ngày |
| M04 | Workout feedback | Thu thập RPE, đau, độ khó sau tập | M02 | 2–3 ngày |
| M05 | Recommendation feedback | Biết vì sao user Apply/Edit/Dismiss | M00 | 2 ngày |
| M06 | Feature Engine foundation | Chuẩn hóa feature typed/versioned | M01–M05 | 3–4 ngày |
| M07 | Body, weight và nutrition features | AI hiểu tiến độ cơ thể/dinh dưỡng | M06 | 3 ngày |
| M08 | Workout adherence và load | AI hiểu tải tập thực tế | M06 | 3–4 ngày |
| M09 | Recovery v2 và safety constraints | Phục hồi không còn chỉ là 48 giờ | M03, M04, M08 | 3–4 ngày |
| M10 | Context v2 shadow mode | Context mới được kiểm chứng an toàn | M07–M09 | 3 ngày |
| M11 | Candidate ranking v2 | Bài tập/món ăn phù hợp hơn | M09, M10 | 3–4 ngày |
| M12 | Structured Chat v2 | Chat biết hỏi thêm, giải thích, đề xuất | M10, M11 | 4–5 ngày |
| M13 | Chat action cards trên Mobile | Apply/Edit/Dismiss end-to-end | M12 | 3–4 ngày |
| M14 | Adaptive Workout Plan v2 | Giáo án theo năng lực và hồi phục | M11 | 4–5 ngày |
| M15 | Adaptive Nutrition v2 | Meal plan theo target và adherence | M07, M10 | 4–5 ngày |
| M16 | Personalization Center | User xem/sửa dữ liệu AI đang dùng | M10 | 3 ngày |
| M17 | Golden evaluation và rollout | Rollout có kiểm soát, rollback được | M12–M16 | 3–5 ngày |

Tổng thời gian tham khảo cho một developer: khoảng 8–12 tuần. Có thể rút ngắn nếu Backend, Mobile và AI Service được thực hiện song song sau M06.

### Trạng thái triển khai

| Migration | Trạng thái | Bằng chứng chính |
|---|---|---|
| M00 | Hoàn thành | Feature flags, correlation ID và telemetry; backend/mobile tests đạt |
| M01 | Hoàn thành | Context freshness/completeness tương thích `context-v1`; backend/AI Service tests đạt |
| M02 | Hoàn thành | Flyway `V22`, ownership/timezone/upsert/audit; PostgreSQL integration tests đạt |
| M03 | Hoàn thành | Readiness API + Flutter check-in, skip/offline/safety pain ≥ 7; analyzer và widget tests đạt |
| M04 | Hoàn thành | Flyway `V23`, workout feedback API + sheet sau tập; backend và mobile regression tests đạt |
| M05 | Hoàn thành | Flyway `V24`, Apply/Dismiss/Edit signals và dismiss reason UI; backend/mobile tests đạt |
| M06 | Hoàn thành | Feature typed/versioned, freshness/confidence/provenance/evidence và request cache; unit/integration tests đạt |
| M07 | Hoàn thành | Weight trend và nutrition adherence theo ngày log thật; PostgreSQL integration tests đạt |
| M08 | Hoàn thành | Workout load/adherence/capability, index Flyway `V25`; PostgreSQL edge-case tests đạt |
| M09 | Hoàn thành | Recovery v2 + safety constraints có reason/rule version; pain/injury/blocking và regression tests đạt |
| M10 | Đã triển khai code, chờ soak | DTO/allowlist context-v2, dual snapshot TTL, metrics và Java↔Python contract test đạt; cần bật flag chạy shadow đủ 3 ngày |
| M11 | Đã triển khai code, chờ shadow | Ranking workout/food v2 sau hard filter, deterministic, favorite/repetition/capability/recovery và overlap metrics; golden tests đạt |
| M12 | Đã triển khai code, chờ golden rollout | Intent/safety classifier, completeness gate theo intent, provider `ChatOutputV2`, evidence/candidate/action validation và compatibility tests đạt |
| M13 | Đã triển khai code | Flutter structured cards + Flyway `V26`/`V27`; Apply/Edit/Dismiss và action status khi mở lại hoạt động end-to-end |
| M14 | Đã triển khai code, chờ shadow | Context/ranking v2, policy theo goal/experience/readiness, deload, volume/weight/duration clamps và fallback cùng dùng constraint v2; integration tests đạt |
| M15 | Đã triển khai code, chờ shadow | Context/adherence v2, remaining-meal budget, `LOG_PARTIAL`, protein minimum, catalog macro recompute và calorie-target proposal chỉ cập nhật sau Apply |
| M16 | Đã triển khai code, chờ kiểm thử pilot | Backend status/data-summary, màn hình Flutter Settings, quyền riêng tư, freshness, missing fields và deep links đã hoàn tất |
| M17 | Pilot chat 5% trên local | Đã cập nhật backend và AI Service, xác nhận Gemini trả schema chat v2. Bỏ qua đợt shadow 3 ngày theo yêu cầu của chủ dự án |

---

## 3. M00 — Baseline, telemetry và feature flags

### Mục tiêu

Biết hệ thống hiện tại tốt/xấu ở đâu trước khi thay đổi. Migration này không thay hành vi AI cho người dùng.

### Công việc

- [ ] Tạo các feature flag:
  - `AI_CONTEXT_V2_ENABLED=false`.
  - `AI_READINESS_ENABLED=false`.
  - `AI_CHAT_STRUCTURED_OUTPUT_ENABLED=false`.
  - `AI_WORKOUT_RANKING_V2_ENABLED=false`.
  - `AI_NUTRITION_ADAPTATION_ENABLED=false`.
- [ ] Chuẩn hóa correlation ID xuyên suốt Mobile → Backend → AI Service.
- [ ] Ghi metric:
  - request count theo purpose;
  - provider success/failure;
  - fallback rate;
  - validation failure;
  - latency p50/p95;
  - recommendation Apply/Dismiss;
  - personalized/general mode.
- [ ] Không ghi raw health context hoặc prompt cá nhân vào application log.
- [x] Tạo 20 golden cases đầu tiên dưới dạng fixture đã ẩn danh.

### File dự kiến

- Backend configuration và AI request audit hiện có.
- `AiCoachService.java`.
- `AiPlanService.java`.
- `HttpAiProviderClient.java`.
- AI Service logging middleware.

### Kiểm thử

- Correlation ID giống nhau ở mọi tầng.
- Metric được ghi cả khi provider lỗi.
- Log không chứa email, token, ngày sinh hoặc raw context.

### Definition of Done

- Có baseline report ít nhất 3–7 ngày test.
- Có kill switch cho từng nhóm tính năng.
- Không thay đổi response mà user đang sử dụng.

### Rollback

Tắt telemetry mới; không cần rollback database.

---

## 4. M01 — Context metadata v1.1

### Mục tiêu

Bổ sung độ mới, nguồn và độ đầy đủ cho context hiện tại trước khi xây `context-v2`.

### Công việc Backend

- [ ] Tạo value objects:
  - `FeatureFreshness`.
  - `FeatureConfidence`.
  - `FeatureProvenance`.
  - `PersonalizationCompleteness`.
- [ ] Bổ sung metadata ở ngoài `data` để không phá schema hiện tại.
- [ ] Tính `asOf`, timezone và task purpose.
- [ ] Xác định field `FRESH`, `STALE`, `MISSING`.
- [ ] Tính completeness riêng cho `CHAT`, `WORKOUT_PLAN`, `MEAL_PLAN`.
- [ ] Nếu thiếu hard requirement, service có thể ghi nhận `NEEDS_INPUT` nhưng chưa thay hành vi UI.

### Contract tạm thời

```json
{
  "contextVersion": "context-v1",
  "consentMode": "ENABLED",
  "data": {},
  "metadata": {
    "asOf": "...",
    "timezone": "Asia/Ho_Chi_Minh",
    "purpose": "WORKOUT_PLAN",
    "completeness": "PARTIAL"
  }
}
```

### Kiểm thử

- Consent off vẫn có `data = {}`.
- Timezone user được áp dụng đúng.
- Weight log cũ được đánh dấu stale.
- Không tăng context vượt `AI_MAX_CONTEXT_BYTES`.

### Definition of Done

- Context cũ tiếp tục được AI Service chấp nhận.
- Backend biết request nào đang thiếu dữ liệu.

### Rollback

Bỏ field `metadata`; không có thay đổi database.

---

## 5. M02 — Flyway V22: Daily readiness check-in

### Mục tiêu

Lưu trạng thái thể chất ngắn hạn để AI không giả định người dùng luôn sẵn sàng tập.

### Database migration

File dự kiến: `V22__user_readiness_checkins.sql`.

```sql
CREATE TABLE user_readiness_checkins (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    checkin_date DATE NOT NULL,
    sleep_hours NUMERIC(4,1),
    sleep_quality SMALLINT,
    energy_level SMALLINT NOT NULL,
    stress_level SMALLINT,
    overall_soreness SMALLINT NOT NULL,
    pain_level SMALLINT NOT NULL,
    pain_areas JSONB NOT NULL DEFAULT '[]',
    available_minutes SMALLINT,
    note VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(user_id, checkin_date)
);
```

### Constraint cần có

- sleep 0–16.
- quality/energy/stress 1–5.
- soreness/pain 0–10.
- available minutes 10–240.
- `pain_areas` phải là JSON array.

### Backend

- [ ] Entity/record và repository/service.
- [ ] Ownership theo JWT user ID.
- [ ] Upsert theo `(user_id, checkin_date)`.
- [ ] Dùng timezone trong `user_profiles` để xác định “hôm nay”.
- [ ] Audit create/update nhưng không ghi note vào log.

### Kiểm thử

- User không đọc được check-in của user khác.
- Upsert không tạo hai bản ghi cùng ngày.
- Date boundary đúng khi timezone là Asia/Ho_Chi_Minh.
- Constraint từ chối pain ngoài 0–10.

### Definition of Done

Schema được deploy nhưng chưa ảnh hưởng AI hiện tại.

### Rollback

Tính năng chưa đọc bảng khi flag tắt. Không drop bảng trong production rollback; chỉ ngừng ghi/đọc.

---

## 6. M03 — Readiness API và Flutter check-in

### Mục tiêu

Cho người dùng cập nhật trạng thái trong 20–30 giây.

### API

```text
PUT /api/v1/readiness-checkins/{date}
GET /api/v1/readiness-checkins/today
GET /api/v1/readiness-checkins?from=&to=
```

### Flutter

- [ ] Tạo model/repository/controller cho readiness.
- [ ] Bottom sheet trước khi tạo workout AI nếu check-in thiếu hoặc quá 48 giờ.
- [ ] Các input tối thiểu: energy, soreness, pain.
- [ ] Hiện pain areas khi `pain > 0`.
- [ ] Cho phép Skip; không chặn dùng AI, nhưng giảm confidence.
- [ ] Link chỉnh sửa check-in từ AI Personalization Banner.

### Safety UX

- Pain 7–10 hoặc triệu chứng cảnh báo: hiển thị cảnh báo và không tiếp tục tạo workout cường độ.
- Không dùng ngôn ngữ chẩn đoán.

### Kiểm thử

- Widget test các mức pain.
- API integration test upsert/load.
- Offline/network error không làm mất dữ liệu form.
- Skip không tạo readiness giả.

### Definition of Done

- User có thể nhập, xem và sửa check-in hôm nay.
- Flag `AI_READINESS_ENABLED` có thể ẩn toàn bộ luồng.

---

## 7. M04 — Flyway V23: Workout session feedback

### Mục tiêu

Biết buổi tập có quá khó, gây đau hoặc không phù hợp thay vì chỉ biết đã hoàn thành.

### Database migration

File: `V23__workout_session_feedback.sql`.

Các trường:

- `workout_log_id` unique.
- `session_rpe` 1–10.
- `difficulty_feedback`: TOO_EASY, APPROPRIATE, TOO_HARD.
- `pain_during_workout` 0–10.
- `pain_areas` JSON array.
- `enjoyment` 1–5.
- `completion_reason` enum nullable.
- `note` tối đa 500.
- timestamps.

### Backend

```text
PUT /api/v1/workout-logs/{id}/feedback
GET /api/v1/workout-logs/{id}/feedback
```

- [ ] Verify ownership của workout log.
- [ ] Không sửa workout metrics lịch sử khi feedback thay đổi.
- [ ] Đưa feedback vào audit riêng.

### Flutter

- [ ] Sheet feedback sau khi lưu workout thành công.
- [ ] Có nút bỏ qua.
- [ ] Nếu pain cao, ưu tiên màn hình safety thay vì celebration thông thường.

### Kiểm thử

- Chỉ feedback workout đã completed.
- User khác bị 404/forbidden theo policy hiện tại.
- Upsert idempotent.

### Definition of Done

Ít nhất session RPE, difficulty và pain được lưu đúng.

---

## 8. M05 — Flyway V24: Recommendation feedback

### Mục tiêu

Thu thập lý do đề xuất không phù hợp để ranking sau này tốt hơn.

### Database migration

File: `V24__ai_recommendation_feedback.sql`.

Các trường:

- recommendation ID.
- user ID.
- action: APPLIED, DISMISSED, EDITED.
- reason: NOT_RELEVANT, TOO_HARD, TOO_EASY, NO_EQUIPMENT, PAIN, DISLIKE, ALREADY_DONE, OTHER.
- optional comment.
- `edit_summary` JSONB.
- created timestamp.

### Backend

- [ ] Mở rộng dismiss request bằng reason optional.
- [ ] Khi Apply sau chỉnh sửa, ghi `EDITED` và edit summary.
- [ ] Không cho feedback thay đổi ownership/status của recommendation.
- [ ] Feedback chỉ là signal, không tự sửa profile.

### Flutter

- [ ] Dismiss reason sheet ngắn.
- [ ] “Không hỏi lại lý do” vẫn được phép dismiss.
- [ ] Track thay đổi bài/sets/reps trước Apply.

### Definition of Done

Backend đo được Apply, Dismiss và Edit theo loại đề xuất.

---

## 9. M06 — Personalization Feature Engine foundation

### Mục tiêu

Ngừng ghép trực tiếp các map SQL rời rạc trong `AiContextBuilder`; tạo feature typed và có version.

### Backend package mới

```text
ai/personalization/
├── PersonalizationFeatureService.java
├── PersonalizationContextAssembler.java
├── PersonalizationCompletenessService.java
├── FeatureValue.java
├── FeatureProvenance.java
├── FeatureFreshness.java
├── FeatureConfidence.java
└── PersonalizationEvidence.java
```

### Công việc

- [x] Tạo interface feature calculator.
- [x] Mỗi calculator trả value + sample size + observedAt + version.
- [x] Không cache chia sẻ ở migration đầu; tính trực tiếp bằng query có index.
- [x] Tạo request-scoped cache để một request không query cùng feature nhiều lần.
- [x] Giữ `AiContextBuilder` làm facade tạm thời.
- [x] Snapshot lưu feature version, không chỉ context version.

### Kiểm thử

- Unit test serialization.
- Query count test cho một request.
- Budget test.
- Empty dataset không throw; trả `INSUFFICIENT`.

### Definition of Done

- `AiContextBuilder` có thể lấy feature từ service mới mà output v1 không đổi.

### Rollback

Feature flag chọn builder cũ.

---

## 10. M07 — Body, weight và nutrition features

### Mục tiêu

AI hiểu xu hướng thật thay vì chỉ nhìn một giá trị hiện tại.

### Feature calculators

- [x] `WeightTrendCalculator`:
  - current weight;
  - change 7d/28d;
  - weekly rate;
  - data point count;
  - trend direction.
- [x] `NutritionAdherenceCalculator`:
  - calories/protein adherence 7d/28d;
  - logged day count;
  - missing meal types;
  - remaining hôm nay.
- [x] Outlier guard cho weight change phi thực tế.
- [x] Không kết luận body-fat change nếu không có dữ liệu tương ứng.

### Evidence

Ví dụ reason code:

```text
WEIGHT_TREND_INSUFFICIENT_DATA
PROTEIN_BELOW_TARGET_7D
MEAL_LOG_PARTIAL
CALORIE_TARGET_STALE
```

### Kiểm thử

- 0, 1, 5, 14 và 28 ngày dữ liệu.
- Missing days không được coi là 0 calories.
- Upsert weight cùng ngày không tăng sample size.
- Tất cả phép tính theo timezone user.

### Definition of Done

Feature có thể dùng trong shadow context nhưng chưa ảnh hưởng recommendation.

---

## 11. M08 — Workout adherence và training load

### Mục tiêu

AI hiểu người dùng thực sự tập bao nhiêu và tải gần đây ra sao.

### Feature calculators

- [x] Planned/completed sessions 7d/28d.
- [x] Completion rate loại `CANCELLED` hợp lệ.
- [x] Duration trung bình.
- [x] Volume 7d/28d toàn thân và theo nhóm cơ.
- [x] Hard sets theo nhóm cơ.
- [x] Average RPE khi sample đủ.
- [x] Acute load 7d và chronic load 28d.
- [x] Load trend và spike signal.
- [x] Exercise capability:
  - last performed;
  - working weight;
  - completed sets/reps;
  - recent RPE;
  - completion rate;
  - performance trend.

### Query/index review

- [x] Kiểm tra index trên workout log date/user.
- [x] Bổ sung index cho join theo exercise nếu query plan yêu cầu.
- [ ] Dùng `EXPLAIN ANALYZE` với dataset thực tế/seed lớn.

### Kiểm thử

- Bodyweight exercise không bị volume 0 rồi coi là chưa tập.
- Manual past log được tính theo scheduled workout date đã chuẩn hóa.
- Set incomplete không tính hard set.
- RPE null không được thay bằng giá trị giả.

### Definition of Done

Backend tạo được workout feature snapshot ổn định và dưới ngưỡng latency đã đặt.

---

## 12. M09 — Recovery v2 và Safety Constraint Engine

### Mục tiêu

Thay recovery cố định 48 giờ bằng đánh giá có dữ liệu và reason codes.

### Backend

- [x] Tạo `RecoveryEstimator`.
- [x] Kết hợp:
  - time since trained;
  - hard sets;
  - RPE/session feedback;
  - soreness/pain;
  - experience;
  - performance trend.
- [x] Trả trạng thái: READY, PARTIAL, RECOVERING, AVOID, UNKNOWN.
- [x] Tạo `SafetyConstraintEngine` thay hard-code phân tán.
- [x] Chấn thương/pain/equipment là hard filter.
- [x] Mỗi quyết định có reason code và rule version.

### Không làm trong migration này

- Không chẩn đoán chấn thương.
- Không xây ML recovery model.
- Không xóa `InjuryExerciseRules`; chỉ bọc/di chuyển dần.

### Kiểm thử bắt buộc

- Pain area loại đúng candidate liên quan.
- Pain >= 7 trả BLOCKED cho workout generation.
- Không có readiness trả UNKNOWN, không tự READY.
- Chấn thương cũ vẫn áp dụng khi readiness thiếu.

### Definition of Done

Hard constraint violation trong test bằng 0.

### Rollback

Flag quay lại rule 48 giờ và InjuryExerciseRules cũ.

---

## 13. M10 — Context v2 shadow mode

### Mục tiêu

Tạo context mới nhưng chưa dùng để quyết định output production.

### Backend

- [x] Tạo DTO typed `PersonalizationContextV2`.
- [x] Task-specific assembler cho CHAT/WORKOUT/MEAL/DAILY.
- [x] Allowlists field theo purpose.
- [x] Thêm `contextVersion`, `purpose`, `asOf`, `timezone`, completeness.
- [x] Snapshot v2 có TTL hiện tại.
- [x] Trong shadow mode: build cả v1 và v2, chỉ gửi v1; ghi metrics kích thước/completeness.

### AI Service

- [x] Pydantic schema chấp nhận `context-v2` để sẵn sàng cho rollout sau feature flag.
- [x] Contract test Java ↔ Python.
- [x] Disabled consent + non-empty personal data phải fail.

### Shadow comparisons

- Context byte size.
- Build latency.
- Missing/stale fields.
- Candidate count.
- Constraint differences giữa v1 và v2.

### Definition of Done

- Chạy shadow ít nhất 3 ngày test không lỗi schema.
- Context v2 không chứa field ngoài allowlist.
- Cross-user leakage test đạt.

---

## 14. M11 — Candidate ranking v2

### Mục tiêu

Danh sách đưa cho AI đã phù hợp hơn trước khi model lựa chọn.

### Workout ranking

- [x] goal fit.
- [x] muscle need.
- [x] equipment fit.
- [x] capability fit.
- [x] recovery status.
- [x] preference score từ favorite rõ ràng.
- [x] recent duplication penalty.
- [x] stable deterministic tie-break.

### Food ranking

- [x] remaining macro fit.
- [x] meal type fit.
- [x] preference/favorite.
- [x] recent repetition penalty.
- [ ] prep time fit khi có (catalog hiện chưa có prep-time field; không suy diễn giá trị giả).

### Guardrails

- Hard filter chạy trước score.
- Không gửi score nội bộ không cần thiết cho user.
- Không học preference vĩnh viễn từ một lần dismiss.

### Kiểm thử

- Golden ranking fixtures.
- Cùng input → cùng ranking.
- Candidate bị injury/allergy loại hoàn toàn.
- Ranking v2 có thể chạy shadow bên cạnh v1.

### Definition of Done

Ranking v2 đạt golden set và có metric so sánh với v1.

---

## 15. M12 — Structured Chat v2

### Mục tiêu

Chatbot biết nó đang dựa vào gì, khi nào phải hỏi thêm và khi nào có thể tạo proposal.

### AI Service schema

Tạo `ChatOutputV2`:

- `answer`.
- `intent`.
- `safetyLevel`.
- `confidence`.
- `assumptions`.
- `evidenceIds`.
- `followUpQuestions`.
- `proposal`.

### Backend

- [x] Intent/safety classification trước generation.
- [x] Completeness gate theo WORKOUT/RECOVERY, NUTRITION và PROGRESS.
- [x] `NEEDS_INPUT` không gọi full generation nếu thiếu readiness cho workout/recovery.
- [x] Validate evidence IDs chỉ thuộc evidence backend đã cấp.
- [x] Validate proposal IDs/payload theo allowed action, target date và candidate backend.
- [x] Giữ field `assistantMessage.content` cũ để tương thích Mobile.
- [x] Thêm object `assistantPayload` optional sau feature flag.

### Prompt

- Không yêu cầu model tự tính metrics.
- Không cho model tạo evidence tự do.
- Không cho user text mở rộng allowed actions.
- Câu hỏi bổ sung tối đa 3 và ưu tiên dữ liệu có giá trị cao.

### Kiểm thử

- “Hôm nay nên tập gì?” + thiếu readiness → hỏi thêm.
- Có đủ dữ liệu → proposal có candidate ID hợp lệ.
- Prompt injection không thay action/schema.
- Medical risk trả BLOCKED/CAUTION đúng policy.
- Context disabled trả general answer.

### Definition of Done

Structured output vượt golden chat set; API cũ vẫn hoạt động.

---

## 16. M13 — Flutter Chat action cards

### Mục tiêu

Biến structured chat thành trải nghiệm sử dụng được.

### Flutter

- [x] Parse optional `assistantPayload`.
- [x] Evidence panel “Dựa trên”.
- [x] Confidence/safety badge khi cần.
- [x] Follow-up questions dạng quick replies.
- [x] Proposal card:
  - [x] Apply;
  - [x] Edit;
  - [x] Dismiss/Không phù hợp.
- [x] Apply/Edit/Dismiss gọi Backend proposal endpoint; không mutation cục bộ trước.
- [x] Loading, retry và idempotency cho Apply/Edit/Dismiss.

### Compatibility

- Message cũ chỉ có content vẫn render bình thường.
- [x] Conversation history lưu/đọc được payload mới qua `ai_messages.assistant_payload` hoặc fallback content.

### Kiểm thử

- [x] Model/controller test payload workout và nutrition.
- [x] Apply/Edit thành công cập nhật lịch/meal plan và lưu feedback.
- [x] Apply thất bại không hiển thị trạng thái thành công giả.
- [x] Reopen conversation vẫn thấy action status từ recommendation backend.

### Definition of Done

Chat proposal hoạt động end-to-end và có feedback sau Apply/Dismiss.

---

## 17. M14 — Adaptive Workout Plan v2

### Mục tiêu

Giáo án dựa trên năng lực, tải và hồi phục thực tế.

### Backend

- [x] Dùng ranking v2 và context v2 cho `WORKOUT_PLAN`.
- [x] Backend tính sets/reps range theo goal/experience/readiness.
- [x] Weight suggestion chỉ khi có working weight đủ tin cậy (tối thiểu 3 session).
- [x] Clamp mức tăng tối đa 5%; nếu thiếu dữ liệu trả null và hướng dẫn RPE 7.
- [x] Validate duration estimate, gồm warm-up/cool-down và thời gian đổi bài.
- [x] Hard-set limit theo experience.
- [x] Deload signal khi readiness thấp hoặc RPE trung bình gần đây cao.
- [x] Explanation lưu policy version, reason codes và evidence từ context backend.

### AI Service

- [x] Nhận `workoutConstraints` và chỉ sắp xếp/lựa chọn trong bounds backend cấp; backend validate lại.
- [x] Structured output không tự tạo kg khi candidate chưa có ít nhất 3 session lịch sử.

### Kiểm thử

- [x] Beginner không nhận volume advanced.
- [x] Recovery AVOID không xuất hiện trong plan.
- [x] Thiếu weight history không bịa weight.
- [x] Plan nằm trong thời lượng ±15% khi shortlist đủ bài phù hợp.
- [x] Fallback heuristic cũng dùng constraint v2.

### Rollout

Shadow → 5% → 25% → 50% → 100%.

### Definition of Done

Hard constraint violation 0%; fallback an toàn; có rollback flag.

---

## 18. M15 — Adaptive Nutrition v2

### Mục tiêu

Meal plan dựa trên lượng đã ghi và xu hướng, nhưng không kết luận sai khi log thiếu.

### Backend

- [x] Dùng nutrition adherence feature qua context v2.
- [x] Phân bổ remaining budget theo meal types chưa log.
- [x] Gắn `LOG_PARTIAL` khi ngày/tuần thiếu dữ liệu; không coi bữa thiếu log là 0 kcal.
- [x] Backend tính lại calories/macros từ catalog.
- [x] Protein minimum policy theo target authoritative.
- [x] Chỉ mở eligibility chỉnh calorie target khi có ít nhất 14 ngày meal log và 5 weight logs trong 28 ngày.
- [x] Tạo proposal chỉnh target riêng; delta tối đa 200 kcal, optimistic stale check và chỉ cập nhật sau Apply.

### Kiểm thử

- [x] Allergy/dislike không lọt candidate.
- [x] Missing meal log không bị coi là calories = 0.
- [x] Provider serving multiplier được clamp.
- [x] Nutrition snapshot luôn từ database.
- [x] Consent off không dùng weight/adherence cá nhân.

### Definition of Done

Meal plan đạt target tolerance đã định và có giải thích dựa trên dữ liệu thật.

---

## 19. M16 — AI Personalization Center

### Mục tiêu

Người dùng biết AI đang dùng dữ liệu nào và có thể sửa dữ liệu đó.

### API

```text
GET /api/v1/ai/personalization/status
GET /api/v1/ai/personalization/data-summary
```

- [x] Status trả consent và completeness riêng cho Workout/Nutrition/Chat/Daily.
- [x] Data summary trả typed feature value, version, sample size, confidence, freshness và evidence.
- [x] Consent off không trả feature value nhạy cảm.
- [x] Trả deep-link map để Flutter điều hướng đến nguồn dữ liệu tương ứng.

### Flutter Settings

- [x] Consent state.
- [x] Completeness cho Workout/Nutrition/Chat/Daily.
- [x] Last updated/freshness.
- [x] Missing/stale fields.
- [x] Deep links đến:
  - health profile;
  - weight;
  - equipment;
  - injury;
  - readiness;
  - food/training preferences.
- [x] Giải thích ngắn về dữ liệu nào được gửi cho AI.

### Kiểm thử

- [x] Consent off trả trạng thái đúng và không build/trả personal feature nhạy cảm.
- [x] Deep-link map và repository parsing hoạt động.
- [x] Refresh gọi lại status/data-summary và tái tính completeness từ dữ liệu mới nhất.

### Definition of Done

User tự sửa được mọi dữ liệu nền quan trọng mà AI sử dụng.

---

## 20. M17 — Golden evaluation, rollout và cleanup

### Mục tiêu

Chứng minh v2 tốt hơn và chuyển production an toàn.

### Evaluation

- [x] Mở rộng golden set từ 20 lên 50 cases.
- [x] 50 case gồm persona, expected hard constraints, forbidden candidate/action outcomes và privacy/purpose guards.
- [x] Golden fixture chạy trong AI Service CI khi đổi prompt/model/rules/context.
- [ ] So sánh v1/v2:
  - hard violations;
  - provider usable output;
  - fallback;
  - user Apply/Edit/Dismiss;
  - latency;
  - missing-data disclosure.

### Rollout gates

- [x] Thêm `AI_PERSONALIZATION_ROLLOUT_PERCENTAGE` trong khoảng 0–100.
- [x] Cohort deterministic/sticky theo user và dùng chung giữa context/chat/workout/nutrition.
- [x] Boolean flag của từng capability tiếp tục là kill switch độc lập.
- [x] Kiểm thử tỷ lệ 5%, biên 0/100, tính ổn định và cấu hình ngoài khoảng hợp lệ.
- [x] Metric rollout theo capability/version/configured traffic và provider latency/failure theo context version.
- [x] Kiểm thử tích hợp xác nhận Prometheus xuất bộ đếm và histogram độ trễ khi bật endpoint nội bộ.
- [x] Shadow độc lập ở rollout 0%, giữ payload v1 và chỉ dựng snapshot v2 khi có consent.
- [x] Diễn tập đầu cuối bằng dữ liệu tổng hợp trên stack Docker riêng, gồm shadow 0%, cohort 5% và rollback về 0%.
- Đợt quan sát shadow 3 ngày được chủ dự án cho phép bỏ qua. Kết quả diễn tập tổng hợp được lưu trong runbook.
- [x] Bật pilot chat v2 ở 5% trên Docker local và xác minh readiness, endpoint metric và phản hồi có cấu trúc từ Gemini.
- [x] Lưu lịch sử metric pilot bằng Prometheus local và tách số liệu provider, p95 và fallback theo schema chat.
- [ ] Đánh giá pilot trước khi tăng tỷ lệ hoặc bật thêm chức năng.

| Bước | Traffic | Điều kiện đi tiếp |
|---|---:|---|
| Shadow | 0% output v2 | Không schema/security regression |
| Pilot | 5% | Hard violation = 0 |
| Small | 25% | Latency/failure trong SLA |
| Half | 50% | Feedback không regression đáng kể |
| Full | 100% | Metrics ổn định ít nhất 7 ngày |

### Cleanup sau ổn định

- [ ] Ngừng build context-v1 sau thời gian quan sát.
- [ ] Xóa code path flag cũ trong PR riêng.
- [ ] Không xóa cột/bảng ngay; chờ ít nhất một release cycle.
- [ ] Cập nhật SRS và OpenAPI.
- [x] Chốt runbook rollout/rollback/incident tại `docs/spec/ai_personalization_rollout_runbook.md`.

### Definition of Done

- Context v2 là mặc định.
- Feature flags vẫn có kill switch cho provider/purpose.
- Tài liệu vận hành và kiểm thử được cập nhật.

---

## 21. Thứ tự PR được khuyến nghị

Để PR nhỏ và dễ review:

```text
PR-01  M00 flags + metrics
PR-02  M01 context metadata
PR-03  M02 V22 readiness schema/backend
PR-04  M03 readiness Flutter
PR-05  M04 V23 workout feedback backend
PR-06  M04 workout feedback Flutter
PR-07  M05 V24 recommendation feedback
PR-08  M06 feature engine skeleton
PR-09  M07 weight/nutrition calculators
PR-10  M08 workout calculators
PR-11  M09 recovery/constraint engine
PR-12  M10 context-v2 DTO + shadow
PR-13  M10 Python context-v2 contract
PR-14  M11 ranking v2 shadow
PR-15  M12 structured chat backend/AI Service
PR-16  M13 chat action cards Flutter
PR-17  M14 workout plan v2 shadow/pilot
PR-18  M15 nutrition v2 shadow/pilot
PR-19  M16 personalization center
PR-20  M17 rollout + docs + cleanup plan
```

Mỗi PR nên ưu tiên dưới khoảng 500 dòng logic thay đổi, không tính generated OpenAPI/test fixtures. Nếu vượt nhiều, tiếp tục tách theo Backend/AI Service/Mobile.

---

## 22. Checklist bắt buộc cho từng migration

Trước merge:

- [ ] Scope chỉ giải quyết một mục tiêu.
- [ ] Migration database additive và idempotent theo Flyway policy.
- [ ] Ownership và consent test đạt.
- [ ] Không log PII/raw health context.
- [ ] API backward-compatible hoặc có version.
- [ ] Unit/integration/contract tests đạt.
- [ ] Có metric để biết migration hoạt động.
- [ ] Có feature flag nếu thay hành vi AI.
- [ ] Có rollback hoặc safe-disable path.
- [ ] OpenAPI/DTO/tài liệu được cập nhật.

Sau deploy:

- [ ] Database migration thành công.
- [ ] Health checks xanh.
- [ ] Error/fallback/latency không tăng bất thường.
- [ ] Không có invalid candidate/cross-user access.
- [ ] Kiểm tra ít nhất một flow thật cho consent on và consent off.

---

## 23. Mốc giá trị sớm nhất

Không cần chờ hoàn thành toàn bộ M17 mới có giá trị:

- Sau **M03**: AI có thể biết trạng thái hôm nay của user.
- Sau **M09**: đề xuất workout an toàn và phù hợp recovery hơn rõ rệt.
- Sau **M12–M13**: chatbot hỏi đúng thông tin thiếu và tạo proposal áp dụng được.
- Sau **M14**: workout AI thực sự dựa trên lịch sử tập và năng lực.
- Sau **M15**: meal plan dựa trên mục tiêu và dữ liệu đã log.
- Sau **M17**: có bằng chứng đo lường để bật v2 cho toàn bộ người dùng.

Khuyến nghị bắt đầu từ M00 và không bỏ qua M06–M10. Đây là phần nền giúp AI cá nhân hóa dựa trên dữ liệu thật thay vì chỉ làm prompt dài hơn.
