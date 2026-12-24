ALTER TABLE workout_schedule_proposals
    DROP CONSTRAINT chk_workout_schedule_proposals_scope;

ALTER TABLE workout_schedule_proposals
    ADD CONSTRAINT chk_workout_schedule_proposals_scope
        CHECK (scope IN ('ONE_DAY', 'WEEK', 'ROADMAP'));
