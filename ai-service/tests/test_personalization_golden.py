from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import pytest
from pydantic import ValidationError

from app.models.schemas import (
    GenerateRequest,
    MealPlanOutput,
    ProposalOutput,
    WorkoutPlanOutput,
)
from app.services.ai_provider import (
    _sanitize_meal_plan,
    _sanitize_proposal,
    _sanitize_workout_plan,
)

FIXTURE_PATH = Path(__file__).parent / "fixtures" / "personalization_golden_v1.json"
CASES: list[dict[str, Any]] = json.loads(FIXTURE_PATH.read_text(encoding="utf-8"))


def _request(case: dict[str, Any]) -> GenerateRequest:
    return GenerateRequest.model_validate(
        {
            "schemaVersion": "1.0",
            "correlationId": f"golden-{case['id']}",
            "requestType": "DAILY_RECOMMENDATION",
            "promptVersion": "golden-v1",
            "renderedPrompt": "Golden evaluation 2026-12-24",
            "context": {
                "contextVersion": "context-v2",
                "purpose": "DAILY_RECOMMENDATION",
                "asOf": "2026-12-24T00:00:00+07:00",
                "timezone": "Asia/Ho_Chi_Minh",
                "consentMode": "ENABLED",
                "features": {},
            },
            "candidates": {
                "foods": [{"id": item} for item in case.get("foods", [])],
                "exercises": [{"id": item} for item in case.get("exercises", [])],
            },
            "allowedActions": case.get("allowedActions", ["NONE"]),
        }
    )


def _context_guard_payload(case: dict[str, Any]) -> dict[str, Any]:
    personal_data = {"persona": case["persona"]} if case["hasFeatures"] else {}
    if case["contextVersion"] == "context-v2":
        context = {
            "contextVersion": "context-v2",
            "purpose": case["purpose"],
            "asOf": "2026-12-24T00:00:00+07:00",
            "timezone": "Asia/Ho_Chi_Minh",
            "consentMode": case["consentMode"],
            "features": personal_data,
        }
    else:
        context = {
            "contextVersion": "context-v1",
            "consentMode": case["consentMode"],
            "data": personal_data,
            "metadata": {
                "purpose": case["purpose"],
                "asOf": "2026-12-24T00:00:00+07:00",
                "timezone": "Asia/Ho_Chi_Minh",
            },
        }
    return {
        "schemaVersion": "1.0",
        "correlationId": f"golden-{case['id']}",
        "requestType": case["requestType"],
        "promptVersion": "golden-v1",
        "renderedPrompt": "Golden persona evaluation",
        "context": context,
        "responseSchemaVersion": case.get("responseSchemaVersion"),
    }


@pytest.mark.parametrize("case", CASES, ids=[case["id"] for case in CASES])
def test_personalization_golden_hard_constraints(case: dict[str, Any]) -> None:
    if case["kind"] == "contextGuard":
        if case["expectedValid"]:
            assert GenerateRequest.model_validate(_context_guard_payload(case))
        else:
            with pytest.raises(ValidationError):
                GenerateRequest.model_validate(_context_guard_payload(case))
        return

    request = _request(case)
    kind = case["kind"]

    if kind == "proposal":
        result = _sanitize_proposal(
            ProposalOutput.model_validate(case["proposal"]), request, case["targetDate"]
        )
        assert result["allowedAction"] == case["expectedAction"]
        actual_ids = [
            result["foodId"] if "foodId" in result else item["exerciseId"]
            for item in result.get("exercises", [result] if "foodId" in result else [])
        ]
        assert actual_ids == case["expectedIds"]
        return

    if kind == "workoutPlan":
        plan = WorkoutPlanOutput.model_validate(
            {
                "planTitle": "Giáo án golden",
                "rationale": "Kiểm tra hard constraints",
                "exercises": [
                    {
                        "exerciseId": exercise_id,
                        "targetSets": 3,
                        "targetRepsMin": 8,
                        "targetRepsMax": 12,
                        "restSeconds": 90,
                    }
                    for exercise_id in case["planExercises"]
                ],
            }
        )
        result = _sanitize_workout_plan(plan, request)
        assert [item["exerciseId"] for item in result["exercises"]] == case["expectedIds"]
        return

    plan = MealPlanOutput.model_validate(
        {
            "rationale": "Kiểm tra hard constraints",
            "meals": [
                {
                    "mealType": meal["type"],
                    "dishName": "Bữa ăn golden",
                    "coachingReason": "Dùng candidate hợp lệ",
                    "items": [
                        {"foodId": food_id, "servingMultiplier": 1} for food_id in meal["foods"]
                    ],
                }
                for meal in case["meals"]
            ],
        }
    )
    result = _sanitize_meal_plan(plan, request)
    assert [meal["mealType"] for meal in result["meals"]] == case["expectedMealTypes"]
    assert [item["foodId"] for meal in result["meals"] for item in meal["items"]] == case[
        "expectedIds"
    ]


def test_golden_fixture_has_fifty_anonymized_unique_cases() -> None:
    assert len(CASES) == 50
    assert len({case["id"] for case in CASES}) == 50
    serialized = json.dumps(CASES, ensure_ascii=False).lower()
    for sensitive_key in ("email", "token", "birthdate", "full_name"):
        assert sensitive_key not in serialized
