package com.viegym.health.domain;

import com.viegym.identity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "health_profiles")
public class HealthProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "date_of_birth", nullable = false)
    private LocalDate dateOfBirth;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Gender gender;

    @Enumerated(EnumType.STRING)
    @Column(name = "calculation_sex", nullable = false, length = 20)
    private CalculationSex calculationSex;

    @Column(name = "height_cm", nullable = false, precision = 5, scale = 2)
    private BigDecimal heightCm;

    @Column(name = "current_weight_kg", nullable = false, precision = 6, scale = 2)
    private BigDecimal currentWeightKg;

    @Column(name = "target_weight_kg", nullable = false, precision = 6, scale = 2)
    private BigDecimal targetWeightKg;

    @Column(name = "workout_days_per_week", nullable = false)
    private int workoutDaysPerWeek;

    @Column(name = "session_duration_minutes", nullable = false)
    private int sessionDurationMinutes;

    @Column(name = "roadmap_weeks", nullable = false)
    private int roadmapWeeks;

    @Enumerated(EnumType.STRING)
    @Column(name = "activity_level", nullable = false, length = 20)
    private ActivityLevel activityLevel;

    @Enumerated(EnumType.STRING)
    @Column(name = "fitness_goal", nullable = false, length = 30)
    private FitnessGoal fitnessGoal;

    @Enumerated(EnumType.STRING)
    @Column(name = "training_experience", nullable = false, length = 30)
    private TrainingExperience trainingExperience;

    @Column(nullable = false, precision = 6, scale = 2)
    private BigDecimal bmi;

    @Column(name = "bmr_kcal", precision = 8, scale = 2)
    private BigDecimal bmrKcal;

    @Column(name = "tdee_kcal", precision = 8, scale = 2)
    private BigDecimal tdeeKcal;

    @Column(name = "calculation_version", nullable = false, length = 30)
    private String calculationVersion;

    @Column(name = "calculated_at", nullable = false)
    private OffsetDateTime calculatedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected HealthProfile() {}

    public HealthProfile(
            User user,
            LocalDate dateOfBirth,
            Gender gender,
            CalculationSex calculationSex,
            BigDecimal heightCm,
            BigDecimal currentWeightKg,
            ActivityLevel activityLevel,
            FitnessGoal fitnessGoal,
            TrainingExperience trainingExperience,
            HealthCalculationResult calculation,
            OffsetDateTime now) {
        this(
                user,
                dateOfBirth,
                gender,
                calculationSex,
                heightCm,
                currentWeightKg,
                currentWeightKg,
                activityLevel,
                fitnessGoal,
                trainingExperience,
                4,
                60,
                8,
                calculation,
                now);
    }

    public HealthProfile(
            User user,
            LocalDate dateOfBirth,
            Gender gender,
            CalculationSex calculationSex,
            BigDecimal heightCm,
            BigDecimal currentWeightKg,
            BigDecimal targetWeightKg,
            ActivityLevel activityLevel,
            FitnessGoal fitnessGoal,
            TrainingExperience trainingExperience,
            int workoutDaysPerWeek,
            int sessionDurationMinutes,
            int roadmapWeeks,
            HealthCalculationResult calculation,
            OffsetDateTime now) {
        this.user = user;
        this.dateOfBirth = dateOfBirth;
        this.gender = gender;
        this.calculationSex = calculationSex;
        this.heightCm = heightCm;
        this.currentWeightKg = currentWeightKg;
        this.targetWeightKg = targetWeightKg;
        this.workoutDaysPerWeek = workoutDaysPerWeek;
        this.sessionDurationMinutes = sessionDurationMinutes;
        this.roadmapWeeks = roadmapWeeks;
        this.activityLevel = activityLevel;
        this.fitnessGoal = fitnessGoal;
        this.trainingExperience = trainingExperience;
        this.bmi = calculation.bmi();
        this.bmrKcal = calculation.bmrKcal();
        this.tdeeKcal = calculation.tdeeKcal();
        this.calculationVersion = HealthCalculator.VERSION;
        this.calculatedAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long id() {
        return id;
    }

    public User user() {
        return user;
    }

    public LocalDate dateOfBirth() {
        return dateOfBirth;
    }

    public Gender gender() {
        return gender;
    }

    public CalculationSex calculationSex() {
        return calculationSex;
    }

    public BigDecimal heightCm() {
        return heightCm;
    }

    public BigDecimal currentWeightKg() {
        return currentWeightKg;
    }

    public BigDecimal targetWeightKg() {
        return targetWeightKg;
    }

    public int workoutDaysPerWeek() {
        return workoutDaysPerWeek;
    }

    public int sessionDurationMinutes() {
        return sessionDurationMinutes;
    }

    public int roadmapWeeks() {
        return roadmapWeeks;
    }

    public ActivityLevel activityLevel() {
        return activityLevel;
    }

    public FitnessGoal fitnessGoal() {
        return fitnessGoal;
    }

    public TrainingExperience trainingExperience() {
        return trainingExperience;
    }

    public BigDecimal bmi() {
        return bmi;
    }

    public BigDecimal bmrKcal() {
        return bmrKcal;
    }

    public BigDecimal tdeeKcal() {
        return tdeeKcal;
    }

    public String calculationVersion() {
        return calculationVersion;
    }

    public OffsetDateTime calculatedAt() {
        return calculatedAt;
    }

    public void update(
            LocalDate dateOfBirth,
            Gender gender,
            CalculationSex calculationSex,
            BigDecimal heightCm,
            ActivityLevel activityLevel,
            FitnessGoal fitnessGoal,
            TrainingExperience trainingExperience,
            BigDecimal targetWeightKg,
            int workoutDaysPerWeek,
            int sessionDurationMinutes,
            int roadmapWeeks,
            HealthCalculationResult calculation,
            OffsetDateTime now) {
        this.dateOfBirth = dateOfBirth;
        this.gender = gender;
        this.calculationSex = calculationSex;
        this.heightCm = heightCm;
        this.activityLevel = activityLevel;
        this.fitnessGoal = fitnessGoal;
        this.trainingExperience = trainingExperience;
        this.targetWeightKg = targetWeightKg;
        this.workoutDaysPerWeek = workoutDaysPerWeek;
        this.sessionDurationMinutes = sessionDurationMinutes;
        this.roadmapWeeks = roadmapWeeks;
        this.bmi = calculation.bmi();
        this.bmrKcal = calculation.bmrKcal();
        this.tdeeKcal = calculation.tdeeKcal();
        this.calculationVersion = HealthCalculator.VERSION;
        this.calculatedAt = now;
        this.updatedAt = now;
    }

    public void updateCurrentWeight(
            BigDecimal currentWeightKg, HealthCalculationResult calculation, OffsetDateTime now) {
        this.currentWeightKg = currentWeightKg;
        this.bmi = calculation.bmi();
        this.bmrKcal = calculation.bmrKcal();
        this.tdeeKcal = calculation.tdeeKcal();
        this.calculationVersion = HealthCalculator.VERSION;
        this.calculatedAt = now;
        this.updatedAt = now;
    }
}
