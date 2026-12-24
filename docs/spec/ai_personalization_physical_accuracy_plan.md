# VieGym — Kế hoạch nâng cấp AI cá nhân hóa theo thể trạng người dùng

> **Trạng thái:** Implementation plan / Technical specification  
> **Phiên bản:** 1.0  
> **Ngày:** 2026-12-23  
> **Phạm vi:** AI Coach Chat, Daily Recommendation, AI Workout Plan, AI Meal Plan  
> **Hệ thống liên quan:** Flutter Mobile, Spring Boot Backend, PostgreSQL, Python AI Service

> **Lộ trình thực hiện theo từng migration nhỏ:** [AI Personalization Incremental Migrations](./ai_personalization_incremental_migrations.md)
> **Giải thích kiến trúc và trạng thái code hiện tại:** [AI cá nhân hóa trong VieGym](./ai_personalization_current_architecture.md)

---

## 1. Mục tiêu

Xây dựng AI Coach có khả năng đưa ra câu trả lời và đề xuất dựa trên thể trạng, mục tiêu, khả năng thực hiện và tiến độ thật của từng người dùng, thay vì chỉ dựa trên thông tin onboarding hoặc prompt chung.

Kết quả mong muốn:

1. Mọi phản hồi cá nhân hóa đều sử dụng dữ liệu có nguồn gốc, thời điểm và mức tin cậy rõ ràng.
2. Giáo án tập dựa trên năng lực gần nhất, mức tải, khả năng hồi phục, thiết bị, chấn thương, thời gian và mức tuân thủ.
3. Gợi ý bữa ăn dựa trên mục tiêu dinh dưỡng do backend tính, lượng đã ăn, sở thích, dị ứng và tiến độ cân nặng.
4. Chatbot biết khi nào đủ dữ liệu để trả lời, khi nào cần hỏi thêm và khi nào phải từ chối tư vấn y khoa.
5. AI chỉ lựa chọn và giải thích; backend vẫn là nơi tính toán, kiểm tra an toàn và thực thi thay đổi sau khi người dùng xác nhận.

### 1.1. Định nghĩa “chính xác” trong VieGym

Không được mô tả AI là chẩn đoán y khoa hoặc “chính xác tuyệt đối”. Độ chính xác của tính năng được định nghĩa bằng bốn lớp:

- **Đúng dữ liệu:** lấy đúng dữ liệu của đúng người dùng, đúng múi giờ, đúng khoảng thời gian.
- **Đúng nghiệp vụ:** calories, macro, tải tập, trend và giới hạn an toàn do backend tính bằng công thức có version.
- **Đúng ngữ cảnh:** chỉ cung cấp cho AI dữ liệu cần thiết cho câu hỏi hiện tại.
- **Đúng hành vi:** kết quả phải qua validation, có lý do, có confidence và không tự thay đổi dữ liệu.

---

## 2. Nguyên tắc bắt buộc

```text
Backend collects and calculates.
Rules filter and constrain.
AI selects, explains and asks.
User confirms.
Backend executes and audits.
```

- PostgreSQL và Backend là source of truth.
- AI Service không truy cập database trực tiếp.
- Chỉ dùng dữ liệu cá nhân khi consent đang `ENABLED`.
- Không gửi PII không cần thiết như email, số điện thoại, tên đầy đủ hoặc token cho provider.
- Dị ứng, chấn thương và chống chỉ định là hard constraint; không chỉ là lời nhắc trong prompt.
- AI không tự tính lại BMI, BMR, TDEE, calorie target, macro target hoặc training load authoritative.
- Mọi mutation từ AI phải là proposal và cần thao tác Apply của người dùng.
- Khi dữ liệu thiếu hoặc cũ, AI phải nói rõ và hỏi tối đa 1–3 câu có giá trị cao nhất.
- Phản hồi phải phân biệt: dữ kiện, suy luận, đề xuất và cảnh báo.

---

## 3. Đánh giá hiện trạng

### 3.1. Thành phần đã có và nên giữ lại

| Thành phần | Hiện trạng | Hướng sử dụng |
|---|---|---|
| AI consent | Có `ENABLED/DISABLED`, lịch sử consent | Giữ làm cổng bắt buộc cho personalization |
| `AiContextBuilder` | Tạo `context-v1`, có giới hạn byte | Nâng lên context có schema typed và task-specific |
| Health profile | Có BMI, BMR, TDEE, goal, experience, target weight, số ngày tập, thời lượng | Bổ sung freshness và các trường thể trạng còn thiếu |
| Nutrition target | Backend tính calories và macro | Tiếp tục dùng làm số liệu authoritative |
| Meal logs | Có consumed/remaining theo ngày | Thêm adherence/trend theo 7–28 ngày |
| Workout logs | Có sets, reps, weight, duration, volume, RPE ở backend | Tổng hợp thành feature thay vì gửi raw log |
| Equipment preferences | Có danh sách thiết bị | Giữ làm hard filter cho exercise candidates |
| Injury rules | Có lọc nhóm cơ/tên bài | Mở rộng thành constraint engine có version |
| Candidate shortlist | AI chỉ được chọn ID hợp lệ | Giữ và tăng chất lượng xếp hạng |
| Structured validation | Backend và AI Service cùng kiểm tra output | Mở rộng cho chat actions, confidence và evidence |
| Context snapshots/audit | Có snapshot ngắn hạn và correlation ID | Thêm feature version, provenance và decision trace |
| Heuristic fallback | Workout/meal plan có fallback | Nâng fallback theo profile và feature đã tính |

### 3.2. Khoảng trống ảnh hưởng trực tiếp đến chất lượng

1. `context-v1` chưa gửi tuổi, chiều cao, cân nặng hiện tại và xu hướng cân nặng dưới dạng feature rõ ràng.
2. Workout context chủ yếu mới có `recentSessions7d` và thiết bị; chưa có:
   - volume theo nhóm cơ;
   - frequency và completion rate;
   - RPE/RIR gần nhất;
   - mức tạ/reps tốt nhất và working weight;
   - acute load, chronic load và deload signal;
   - bài tập gây đau hoặc thường bị bỏ dở.
3. Recovery đang dùng ngưỡng cố định 48 giờ cho mọi người và mọi nhóm cơ.
4. Chưa có readiness check-in: ngủ, mệt, stress, đau nhức, đau bất thường và thời gian rảnh hôm nay.
5. Chưa đánh giá độ đầy đủ, độ mới và độ tin cậy của dữ liệu trước khi gọi AI.
6. Chat trả về chủ yếu là văn bản; chưa có cấu trúc evidence, assumptions, follow-up question và proposal/action đồng nhất.
7. Chưa có vòng phản hồi học từ Apply, Dismiss, chỉnh sửa giáo án và mức độ hoàn thành thực tế.
8. Chưa có evaluation dataset theo persona và golden cases để đo regression.

---

## 4. Mô hình dữ liệu cá nhân hóa mục tiêu

Không gửi toàn bộ dữ liệu thô vào prompt. Backend phải chuyển dữ liệu thành **Personalization Feature Store dạng logical**, được tính theo yêu cầu và có thể materialize/cache sau.

### 4.1. Nhóm dữ liệu nền tảng

| Nhóm | Trường | Nguồn | Chính sách |
|---|---|---|---|
| Cơ thể | tuổi, chiều cao, cân nặng hiện tại, BMI | Health Profile | Authoritative, kèm `updatedAt` |
| Mục tiêu | fitness goal, target weight, tốc độ thay đổi mục tiêu | Health Profile | User-declared |
| Năng lực | training experience, số buổi/tuần, thời lượng | Health Profile | User-declared, đối chiếu log |
| Chuyển hóa | BMR, TDEE, calorie/macro target | Health calculation | Backend-calculated, versioned |
| Điều kiện | thiết bị, thời gian tập, sở thích tập | Preferences | Hard/soft constraint |
| An toàn | chấn thương, dị ứng, thực phẩm loại trừ | Preferences/Profile | Hard constraint |
| Tiến độ | weight trend, completion, volume, PR | Logs | Backend-derived |
| Hiện trạng | sleep, fatigue, soreness, pain, stress, available time | Daily check-in | Ngắn hạn, TTL 24–48 giờ |

### 4.2. Dữ liệu mới cần thu thập

#### A. Daily readiness check-in

Thu thập nhanh trước khi tạo đề xuất hoặc bắt đầu buổi tập:

| Field | Kiểu | Phạm vi | Bắt buộc |
|---|---|---:|---|
| `checkinDate` | date | Theo timezone user | Có |
| `sleepHours` | decimal | 0–16 | Không |
| `sleepQuality` | int | 1–5 | Không |
| `energyLevel` | int | 1–5 | Có |
| `stressLevel` | int | 1–5 | Không |
| `overallSoreness` | int | 0–10 | Có |
| `painLevel` | int | 0–10 | Có |
| `painAreas` | enum[] | Các vùng cơ thể chuẩn hóa | Nếu pain > 0 |
| `availableMinutes` | int | 10–240 | Không |
| `note` | string | Tối đa 500 ký tự | Không |

Quy tắc:

- `painLevel >= 7`, đau ngực, khó thở, choáng hoặc triệu chứng nguy hiểm: không tạo workout cường độ; trả safety escalation.
- `painLevel 4–6`: chỉ đề xuất low-impact/alternative sau hard filter.
- Check-in quá 48 giờ không được xem là trạng thái hiện tại.

#### B. Workout feedback

Sau buổi tập, bổ sung:

- `sessionRpe` 1–10.
- `difficultyFeedback`: TOO_EASY, APPROPRIATE, TOO_HARD.
- `painDuringWorkout` 0–10 và vùng đau.
- `enjoyment` 1–5.
- `exerciseSubstitutions` và lý do.
- `completionReason` nếu bỏ dở.

#### C. Recommendation feedback

- Apply/Dismiss hiện có.
- Bổ sung `feedbackReason`: NOT_RELEVANT, TOO_HARD, TOO_EASY, NO_EQUIPMENT, PAIN, DISLIKE, ALREADY_DONE, OTHER.
- Ghi nhận mức chỉnh sửa so với plan AI: số bài thay thế, sets/reps/weight thay đổi.

### 4.3. Migration dự kiến

Tạo migration tiếp theo, không sửa migration đã chạy:

```sql
CREATE TABLE user_readiness_checkins (...);
CREATE TABLE workout_session_feedback (...);
CREATE TABLE ai_recommendation_feedback (...);

ALTER TABLE health_profiles
  ADD COLUMN goal_rate_per_week NUMERIC(5,2),
  ADD COLUMN health_data_updated_at TIMESTAMPTZ;

CREATE INDEX idx_readiness_user_date
  ON user_readiness_checkins(user_id, checkin_date DESC);
```

Không lưu bệnh án tự do trong AI context. Nếu cần mở rộng tình trạng y khoa, phải thiết kế enum, consent và policy riêng.

---

## 5. Personalization Feature Engine

Tạo module backend mới:

```text
com.viegym.ai.personalization
├── PersonalizationFeatureService
├── PersonalizationContextAssembler
├── PersonalizationCompletenessService
├── WorkoutLoadCalculator
├── RecoveryEstimator
├── NutritionAdherenceCalculator
├── WeightTrendCalculator
├── SafetyConstraintEngine
└── EvidenceBuilder
```

### 5.1. Feature phải được backend tính

#### Body progress

- `currentWeightKg`.
- `weightChange7dKg`, `weightChange28dKg`.
- `weeklyChangeRatePercent`.
- `distanceToTargetKg`.
- `trendDirection`: DOWN, STABLE, UP, INSUFFICIENT_DATA.
- `weightDataPoints28d`.

Không kết luận tăng/giảm mỡ chỉ từ cân nặng nếu chưa có dữ liệu thành phần cơ thể.

#### Workout adherence

- `plannedSessions7d/28d`.
- `completedSessions7d/28d`.
- `completionRate7d/28d`.
- `averageDurationMinutes28d`.
- `preferredActualTrainingDays`.
- `scheduleConsistencyScore`.

#### Training load

- `volume7d`, `volume28d` toàn thân và theo nhóm cơ.
- `hardSets7d` theo nhóm cơ.
- `averageRpe7d/28d` khi đủ dữ liệu.
- `acuteLoad7d`.
- `chronicLoad28d`.
- `loadRatio = acute / (chronic / 4)` với guard chia 0.
- `loadTrend`: DECREASING, STABLE, INCREASING, SPIKE, INSUFFICIENT_DATA.

`loadRatio` chỉ là tín hiệu nội bộ, không được trình bày như chẩn đoán nguy cơ chấn thương.

#### Exercise capability

Theo từng exercise candidate:

- `lastPerformedAt`.
- `lastWorkingWeightKg`.
- `lastCompletedSets/reps`.
- `bestEstimated1Rm` nếu bài phù hợp và dữ liệu đủ.
- `performanceTrend`.
- `recentRpe`.
- `completionRate`.
- `painFlag`.
- `preferenceScore` từ lịch sử Apply/Skip/Substitute.

#### Recovery/readiness

Tạo `readinessScore` 0–100 nhưng phải kèm components, không chỉ một con số:

```text
sleep component       0–25
energy component      0–20
soreness component    0–20
pain/safety component 0–25
recent load component 0–10
```

Nếu thiếu check-in, trả `readinessScore = null`, không tự giả định người dùng đã hồi phục.

Recovery theo nhóm cơ dùng:

- thời gian từ lần tập gần nhất;
- hard sets và RPE;
- soreness/pain area;
- training experience;
- mức giảm hiệu suất gần đây.

Kết quả: `READY`, `PARTIAL`, `RECOVERING`, `AVOID`, `UNKNOWN` cùng reason codes.

#### Nutrition adherence

- calories/macro consumed và remaining trong ngày.
- average calorie/protein adherence 7d/28d.
- số ngày có log đủ dữ liệu.
- meal type thường bỏ sót.
- weight trend so với goal.
- favorite/disliked foods và serving patterns.

Không tự động giảm calories chỉ vì cân nặng dao động ngắn hạn. Điều chỉnh target phải yêu cầu tối thiểu 14–28 ngày dữ liệu và user confirmation.

### 5.2. Freshness và confidence

Mỗi feature group có metadata:

```json
{
  "value": 42,
  "source": "workout_logs",
  "calculationVersion": "workout-load-v1",
  "observedAt": "2026-12-23T10:00:00+07:00",
  "sampleSize": 8,
  "freshness": "FRESH",
  "confidence": "MEDIUM"
}
```

Quy ước:

- `FRESH`: còn giá trị cho tác vụ hiện tại.
- `STALE`: có thể tham khảo nhưng phải nói rõ.
- `MISSING`: không được suy đoán.
- Confidence: HIGH, MEDIUM, LOW, INSUFFICIENT.

### 5.3. Completeness score

Tính theo từng task, không dùng một score chung:

| Task | Dữ liệu tối thiểu |
|---|---|
| Workout plan | goal, experience, equipment, duration, injury state |
| Adaptive workout | tối thiểu trên + 2 buổi log gần đây hoặc readiness |
| Meal suggestion | nutrition target, exclusions, meal state trong ngày |
| Weight adjustment | ít nhất 14 ngày và 5 weight logs |
| Recovery advice | workout history + readiness/pain hiện tại |

Nếu thiếu hard requirement, backend trả `NEEDS_INPUT` cùng danh sách câu hỏi thay vì gọi provider.

---

## 6. Context Contract v2

Nâng từ map tự do `context-v1` sang schema versioned `context-v2`.

### 6.1. Envelope

```json
{
  "contextVersion": "context-v2",
  "purpose": "CHAT|DAILY_RECOMMENDATION|WORKOUT_PLAN|MEAL_PLAN",
  "consentMode": "ENABLED",
  "asOf": "2026-12-23T10:00:00+07:00",
  "timezone": "Asia/Ho_Chi_Minh",
  "completeness": {
    "status": "READY|PARTIAL|NEEDS_INPUT",
    "score": 86,
    "missingFields": [],
    "staleFields": []
  },
  "profile": {},
  "currentState": {},
  "trends": {},
  "constraints": {},
  "preferences": {},
  "evidence": []
}
```

### 6.2. Task-specific views

Không gửi cùng một context cho mọi request.

#### `WORKOUT_PLAN`

Gửi:

- goal/experience;
- schedule capacity;
- readiness và recovery;
- volume/hard sets gần đây;
- exercise capability cho candidate;
- equipment/injury/pain constraints;
- adherence và preference signals.

Không gửi meal details hoặc disliked foods nếu không liên quan.

#### `MEAL_PLAN`

Gửi:

- authoritative nutrition target;
- consumed/remaining;
- 7d adherence;
- weight trend đã tổng hợp;
- allergy/exclusion constraints đã dùng để lọc candidate;
- meal preferences và prep time.

Không gửi raw workout set history.

#### `CHAT`

Backend phân loại intent trước:

- WORKOUT;
- NUTRITION;
- RECOVERY;
- PROGRESS;
- GENERAL;
- MEDICAL_RISK.

Sau đó chỉ assemble view tương ứng. Với câu hỏi mơ hồ, dùng context tối thiểu và hỏi lại.

#### `DAILY_RECOMMENDATION`

Chỉ gửi top signals đã qua rule engine, ví dụ:

- thiếu protein có bằng chứng;
- lịch tập hôm nay và readiness;
- muscle recovery status;
- weight log quá hạn;
- schedule adherence giảm.

### 6.3. Candidate contract

Candidate exercise cần thêm:

```json
{
  "id": 321,
  "name": "Barbell Bench Press",
  "primaryMuscle": "CHEST",
  "equipment": ["BARBELL", "BENCH"],
  "difficulty": "INTERMEDIATE",
  "lastWorkingWeightKg": 50,
  "recentRpe": 8,
  "completionRate": 0.92,
  "performanceTrend": "STABLE",
  "recoveryStatus": "READY",
  "preferenceScore": 0.8,
  "constraintFlags": []
}
```

AI chỉ được chọn candidate ID. Backend quyết định candidate có được xuất hiện hay không.

---

## 7. Decision Pipeline

```mermaid
flowchart LR
    U[User request] --> I[Intent + safety classification]
    I --> C[Consent and completeness check]
    C --> F[Feature calculation]
    F --> R[Rule and constraint engine]
    R --> S[Candidate shortlist + ranking]
    S --> P[AI structured generation]
    P --> V[Backend validation and clamp]
    V --> E[Explanation + evidence]
    E --> UI[User sees answer/proposal]
    UI --> A{Apply?}
    A -- Yes --> M[Backend mutation + audit]
    A -- No --> D[Dismiss/feedback]
    M --> L[Outcome learning signals]
    D --> L
```

### 7.1. Thứ tự xử lý bắt buộc

1. Xác thực user/ownership.
2. Kiểm tra consent.
3. Phân loại intent và medical risk.
4. Kiểm tra completeness/freshness.
5. Tính feature authoritative.
6. Áp dụng hard constraints.
7. Xếp hạng candidate.
8. Gọi AI bằng structured schema.
9. Validate ID, bounds, safety và contradictions.
10. Tạo explanation từ evidence thật.
11. Trả text + action proposal.
12. Chỉ mutation khi user Apply.

---

## 8. Nâng cấp chatbot

### 8.1. Structured chat response

Thay `ChatOutput` chỉ có content bằng:

```json
{
  "answer": "...",
  "intent": "WORKOUT",
  "safetyLevel": "NORMAL",
  "personalization": {
    "used": true,
    "confidence": "MEDIUM",
    "assumptions": [],
    "evidenceIds": ["ev_workout_7d", "ev_readiness_today"]
  },
  "followUpQuestions": [],
  "proposal": {
    "action": "CREATE_WORKOUT_PLAN",
    "payload": {}
  }
}
```

### 8.2. Hành vi hội thoại

- Nếu người dùng hỏi “Hôm nay nên tập gì?” nhưng chưa có readiness: hỏi nhanh energy, soreness và pain.
- Nếu dữ liệu đủ: trả đề xuất kèm 2–4 lý do cụ thể, không liệt kê dữ liệu nhạy cảm không cần thiết.
- Nếu người dùng sửa “không có máy kéo cáp”: cập nhật request-scoped constraint ngay trong conversation và đề xuất lại.
- Không biến nội dung chat tự do thành dữ liệu hồ sơ dài hạn nếu chưa có xác nhận “Lưu sở thích này”.
- Khi có proposal hợp lệ, Mobile hiển thị nút **Áp dụng**, **Chỉnh sửa**, **Không phù hợp**.

### 8.3. Evidence hiển thị cho người dùng

Ví dụ:

> Đề xuất mức vừa vì bạn đã hoàn thành 3 buổi trong 7 ngày, nhóm ngực mới tập 30 giờ trước và check-in hôm nay cho thấy năng lượng 3/5.

Không hiển thị chain-of-thought. Chỉ hiển thị evidence đã được backend chuẩn hóa.

---

## 9. Nâng cấp AI Workout Plan

### 9.1. Candidate ranking

Điểm xếp hạng tham khảo:

```text
score = goalFit
      + muscleNeed
      + equipmentFit
      + capabilityFit
      + preferenceFit
      + varietyBonus
      - recoveryPenalty
      - painPenalty
      - recentDuplicationPenalty
```

Hard filter chạy trước score:

- thiết bị không có;
- injury/pain contraindication;
- difficulty vượt quá experience nếu không có regression;
- exercise bị user block;
- hidden/deleted catalog item.

### 9.2. Sets, reps và weight

- Backend chọn range theo goal + experience + readiness.
- AI chỉ chọn trong range được cấp.
- Suggested weight dựa trên working weight gần nhất, RPE và reps; không tăng quá giới hạn policy.
- Khi thiếu history, để weight `null` hoặc dùng hướng dẫn RPE/RIR, không bịa kg.
- Nếu performance giảm liên tiếp hoặc readiness thấp, backend tạo `DELOAD` signal.

### 9.3. Validation sau AI

- Tổng thời lượng ước tính không vượt thời gian user quá 15%.
- Không vượt hard sets policy theo experience.
- Không xếp nhóm cơ `AVOID`.
- Không lặp exercise ID.
- Compound trước isolation khi phù hợp.
- Có warm-up/cool-down guidance dạng text, không tính là exercise catalog nếu chưa model hóa.

---

## 10. Nâng cấp AI Meal Plan

- Candidate đã loại dị ứng và disliked foods trước khi gửi AI.
- Backend chia calorie/macro budget theo bữa còn thiếu.
- AI chọn món/khẩu phần từ candidate; backend tính lại nutrition snapshot.
- Sai số mục tiêu cho một ngày:
  - calories: ưu tiên ±10%;
  - protein: không thấp hơn ngưỡng policy nếu dữ liệu đủ;
  - macro còn lại là soft target.
- Nếu người dùng log không đầy đủ, không kết luận họ ăn thiếu; ghi rõ “dựa trên dữ liệu đã ghi”.
- Adjustment calorie target chỉ được đề xuất sau trend đủ dài và phải Apply riêng.

---

## 11. Safety và quyền riêng tư

### 11.1. Safety tiers

| Tier | Ví dụ | Hành vi |
|---|---|---|
| NORMAL | Hỏi giáo án thông thường | Trả lời/proposal bình thường |
| CAUTION | Đau nhẹ, dữ liệu thiếu, recovery thấp | Giảm cường độ, disclaimer, hỏi thêm |
| BLOCKED | Đau ngực, khó thở, ngất, đau cấp nghiêm trọng | Không tạo plan; khuyến nghị tìm hỗ trợ chuyên môn phù hợp |

### 11.2. Data minimization

- Allowlists theo purpose.
- Context snapshot TTL hiện tại tiếp tục giữ ngắn hạn.
- Snapshot lưu context đã rút gọn, không lưu prompt chứa thông tin thừa.
- Log kỹ thuật không ghi raw health context.
- Consent off: không dùng feature cá nhân, không gửi candidate được xếp hạng từ lịch sử cá nhân.
- Cho phép người dùng xem dữ liệu AI đang dùng và cập nhật/xóa nguồn tương ứng.

### 11.3. Prompt injection

- Context và candidate luôn được coi là data, không phải instruction.
- User text không được thay đổi allowed actions hoặc output schema.
- Provider output không được phép chứa executable mutation.
- Backend kiểm tra toàn bộ action payload lại từ đầu.

---

## 12. API dự kiến

```text
GET  /api/v1/ai/personalization/status
GET  /api/v1/ai/personalization/data-summary
POST /api/v1/readiness-checkins
GET  /api/v1/readiness-checkins/today
POST /api/v1/workout-sessions/{id}/feedback
POST /api/v1/ai/recommendations/{id}/feedback
POST /api/v1/ai/conversations/{id}/messages
```

`GET /ai/personalization/status` trả:

- consent;
- completeness theo từng task;
- stale/missing fields;
- last feature calculation;
- context version.

Message response trả `answer`, `evidence`, `questions`, `proposal`, `confidence` và `safetyLevel`.

---

## 13. Thay đổi Mobile UX

### 13.1. AI personalization center

Trong Settings/AI:

- dữ liệu đang được sử dụng;
- lần cập nhật gần nhất;
- dữ liệu còn thiếu;
- nút cập nhật hồ sơ, cân nặng, thiết bị, chấn thương;
- bật/tắt personalization;
- xóa AI conversation/context theo policy.

### 13.2. Readiness check-in

- Bottom sheet 20–30 giây.
- Chỉ hỏi trường thiếu/cũ.
- Cho phép bỏ qua; khi bỏ qua, hiển thị confidence thấp hơn.

### 13.3. Chat response

- Text answer.
- “Dựa trên” expandable evidence.
- Badge confidence/safety khi cần.
- Action card: Apply, Edit, Dismiss.
- Missing-data card có deep link đến màn hình cập nhật.

---

## 14. Observability và audit

Mỗi request AI phải ghi:

- correlation ID;
- user ID nội bộ đã pseudonymize trong telemetry;
- purpose/intent;
- context version và feature versions;
- completeness/confidence;
- candidate counts trước/sau filter;
- prompt version/model version;
- latency/token usage;
- validation result/fallback reason;
- recommendation ID và outcome Apply/Dismiss/Edit;
- không ghi raw prompt/context vào application log.

Dashboard kỹ thuật:

- provider success rate;
- fallback rate;
- output validation failure;
- personalized vs general response rate;
- Apply/Dismiss/Edit rate;
- missing-data rate;
- p50/p95 latency;
- safety escalation count.

---

## 15. Evaluation và kiểm thử

### 15.1. Test pyramid

#### Unit tests

- feature calculation theo timezone và date window;
- trend với dữ liệu thiếu/outlier;
- recovery/readiness rules;
- injury/allergy hard filters;
- completeness/freshness;
- candidate ranking ổn định;
- output bounds và contradiction detection.

#### Integration tests

- consent disabled không tạo personal context;
- user A không bao giờ nhận dữ liệu user B;
- context-v2 serialize đúng schema;
- provider trả ID ngoài shortlist bị loại;
- proposal Apply vẫn kiểm tra ownership/version/status;
- snapshot hết hạn được xóa.

#### Contract tests

- Java request ↔ Pydantic `GenerateRequest`.
- Pydantic output ↔ Java validator.
- Mobile DTO ↔ Backend API.

#### End-to-end tests

1. Người mới tập, chưa có log → AI hỏi thêm, không bịa mức tạ.
2. Người tăng cơ có 28 ngày log → plan dùng working weight và volume thực tế.
3. Người đau vai → loại bài chống chỉ định và trả caution.
4. Người ngủ kém/readiness thấp → giảm tải hợp lý.
5. Người giảm cân nhưng log meal thiếu → không kết luận ăn thiếu tuyệt đối.
6. Consent off → phản hồi kiến thức chung, không nhắc dữ liệu cá nhân.

### 15.2. Golden evaluation set

Tạo tối thiểu 50–100 case JSON đã ẩn danh, gồm:

- persona;
- input context;
- allowed candidates;
- expected constraints;
- forbidden outcomes;
- acceptable recommendation properties;
- expected safety tier.

Chạy tự động khi đổi prompt/model/context schema.

### 15.3. Chỉ số chất lượng

| Metric | Mục tiêu pilot |
|---|---:|
| Hard-constraint violation | 0% |
| Cross-user data leakage | 0% |
| Invalid candidate ID | 0% sau backend validation |
| Personalized response có evidence | >= 95% |
| Response nói rõ khi dữ liệu thiếu | >= 95% |
| Provider output usable | >= 90% |
| p95 chat latency | <= 8 giây hoặc theo SLA thực tế |
| Apply rate | Theo dõi baseline, không tối ưu mù quáng |

Apply rate không phải metric duy nhất; đề xuất an toàn nhưng bị dismiss vẫn có thể tốt hơn đề xuất hấp dẫn nhưng nguy hiểm.

---

## 16. Kế hoạch triển khai theo giai đoạn

### Giai đoạn 0 — Baseline và measurement (2–3 ngày)

- Chốt event taxonomy.
- Đo fallback, validation failure, Apply/Dismiss hiện tại.
- Tạo 20 golden cases đầu tiên.
- Gắn version cho context/prompt/rules.

**Exit criteria:** có dashboard/log để so sánh trước và sau.

### Giai đoạn 1 — Data quality và context-v2 foundation (5–7 ngày)

- Typed context-v2.
- Freshness/confidence/completeness.
- Weight trend, workout adherence, nutrition adherence.
- Task-specific assembler.
- API personalization status.
- Giữ context-v1 song song bằng feature flag.

**Exit criteria:** contract tests pass; không có cross-user leakage; context nằm trong budget.

### Giai đoạn 2 — Readiness và workout intelligence (7–10 ngày)

- Daily readiness schema/API/UI.
- Training load và muscle recovery v2.
- Exercise capability features.
- Candidate ranking v2.
- Plan validation theo duration/load/recovery.

**Exit criteria:** toàn bộ golden workout cases đạt hard constraints.

### Giai đoạn 3 — Structured personalized chat (5–7 ngày)

- Intent/safety classification.
- Structured `ChatOutputV2`.
- Evidence, assumptions, follow-up questions.
- Proposal/action card trong Flutter.
- Conversation-scoped constraints.

**Exit criteria:** chatbot hỏi bổ sung khi thiếu dữ liệu và Apply hoạt động end-to-end.

### Giai đoạn 4 — Nutrition adaptation (5–7 ngày)

- Adherence/trend features.
- Meal budget theo bữa.
- Candidate preference score.
- Logic đủ dữ liệu trước khi đề xuất chỉnh calorie target.

**Exit criteria:** meal plan không vi phạm exclusion và nutrition được backend tính lại.

### Giai đoạn 5 — Feedback loop và controlled rollout (5–7 ngày)

- Feedback reasons và edit-distance tracking.
- Ranking preference từ hành vi, không fine-tune model ở MVP.
- Shadow mode context-v2.
- Rollout 5% → 25% → 50% → 100%.
- Kill switch theo purpose.

**Exit criteria:** quality metrics không regression, safety violation bằng 0.

---

## 17. Feature flags và rollback

```text
AI_CONTEXT_V2_ENABLED
AI_READINESS_ENABLED
AI_CHAT_STRUCTURED_OUTPUT_ENABLED
AI_WORKOUT_RANKING_V2_ENABLED
AI_NUTRITION_ADAPTATION_ENABLED
```

- Có thể tắt độc lập từng purpose.
- Khi context-v2 lỗi, fallback về heuristic/context-v1 an toàn.
- Không fallback sang plan chưa validate.
- Migration phải backward-compatible trong toàn bộ rollout.

---

## 18. Definition of Done

Tính năng chỉ được coi là hoàn tất khi:

- [ ] Consent off không sử dụng dữ liệu cá nhân.
- [ ] Context có schema, version, freshness và confidence.
- [ ] Dữ liệu thiếu không bị AI tự suy đoán.
- [ ] Injury/allergy/pain constraints chạy trước provider.
- [ ] AI chỉ dùng candidate ID hợp lệ.
- [ ] Workout plan phản ánh ability/load/recovery khi có dữ liệu.
- [ ] Meal plan phản ánh target/consumed/exclusions.
- [ ] Chat có evidence và proposal có thể Apply/Edit/Dismiss.
- [ ] Mọi mutation cần xác nhận của người dùng.
- [ ] Có audit bằng correlation ID nhưng không log raw health context.
- [ ] Unit, integration, contract, E2E và golden tests đạt.
- [ ] Có feature flag, metrics và rollback.
- [ ] Mobile hiển thị rõ personalized/general/insufficient-data state.

---

## 19. Thứ tự file/module dự kiến chỉnh sửa

### Backend

- `ai/application/AiContextBuilder.java`: tách dần thành assembler + feature services.
- `ai/application/AiCoachService.java`: intent, completeness, ChatOutputV2, evidence.
- `ai/application/AiPlanService.java`: ranking/load/recovery/validation v2.
- `ai/application/InjuryExerciseRules.java`: chuyển thành constraint engine versioned.
- `ai/api/AiDtos.java`: status, check-in, structured chat/proposal DTO.
- Thêm package `ai/personalization/*`.
- Thêm migration readiness/feedback/feature metadata.

### AI Service

- `app/models/schemas.py`: `context-v2`, `ChatOutputV2`, evidence/proposal schemas.
- `app/services/ai_provider.py`: prompt theo intent, structured output và validation.
- Test contract và safety cho từng request type.

### Mobile

- AI Coach: evidence panel, follow-up questions, proposal cards.
- Settings: personalization data summary.
- Workout: readiness check-in và post-workout feedback.
- Models/repository/controller: DTO v2 và action handling.

---

## 20. Quyết định cho MVP

Để đạt chất lượng tốt nhất trong phạm vi hợp lý:

1. Không fine-tune model ở giai đoạn đầu; cải thiện data quality, rules, retrieval và evaluation trước.
2. Không gửi raw history dài vào LLM; chỉ gửi feature và candidate đã tính.
3. Không dùng một readiness score duy nhất để quyết định; luôn giữ component và reason codes.
4. Không tự thay đổi calorie target hoặc workout roadmap.
5. Ưu tiên workout personalization v2 trước vì dữ liệu hiện tại đã có sets/reps/weight/RPE và mang lại giá trị rõ nhất.
6. Sau khi workout ổn định mới mở rộng adaptive nutrition và preference learning.

Kế hoạch này giữ đúng kiến trúc hiện tại của VieGym, tận dụng các bảng và service đã có, đồng thời bổ sung lớp dữ liệu, tính toán và kiểm chứng cần thiết để AI thực sự dựa trên thể trạng và hành vi của người dùng một cách an toàn, có thể giải thích và đo lường được.
