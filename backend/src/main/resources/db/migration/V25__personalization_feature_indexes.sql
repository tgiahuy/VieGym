CREATE INDEX IF NOT EXISTS idx_workout_exercise_logs_log_exercise
    ON workout_exercise_logs (workout_log_id, exercise_id);

CREATE INDEX IF NOT EXISTS idx_workout_set_logs_exercise_completed
    ON workout_set_logs (workout_exercise_log_id, completed);

CREATE INDEX IF NOT EXISTS idx_workout_logs_user_schedule_completed
    ON workout_logs (user_id, workout_schedule_id, completed_at DESC);
