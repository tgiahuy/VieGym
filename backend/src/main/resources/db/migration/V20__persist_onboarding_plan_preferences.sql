-- Persist the planning fields collected by health onboarding.
ALTER TABLE health_profiles
    ADD COLUMN target_weight_kg NUMERIC(6,2) DEFAULT 65.00,
    ADD COLUMN workout_days_per_week INTEGER NOT NULL DEFAULT 4,
    ADD COLUMN session_duration_minutes INTEGER NOT NULL DEFAULT 60,
    ADD COLUMN roadmap_weeks INTEGER NOT NULL DEFAULT 8;

UPDATE health_profiles
SET target_weight_kg = current_weight_kg
WHERE target_weight_kg IS NULL;

ALTER TABLE health_profiles
    ALTER COLUMN target_weight_kg SET NOT NULL,
    ADD CONSTRAINT chk_health_profiles_target_weight_kg CHECK (target_weight_kg > 0),
    ADD CONSTRAINT chk_health_profiles_workout_days CHECK (workout_days_per_week BETWEEN 1 AND 7),
    ADD CONSTRAINT chk_health_profiles_session_duration CHECK (session_duration_minutes BETWEEN 15 AND 240),
    ADD CONSTRAINT chk_health_profiles_roadmap_weeks CHECK (roadmap_weeks BETWEEN 2 AND 52);
