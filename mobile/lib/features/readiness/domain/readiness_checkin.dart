enum PainArea {
  headNeck('HEAD_NECK', 'Đầu / cổ'),
  shoulder('SHOULDER', 'Vai'),
  chest('CHEST', 'Ngực'),
  upperBack('UPPER_BACK', 'Lưng trên'),
  lowerBack('LOWER_BACK', 'Lưng dưới'),
  elbow('ELBOW', 'Khuỷu tay'),
  wristHand('WRIST_HAND', 'Cổ tay / bàn tay'),
  hip('HIP', 'Hông'),
  knee('KNEE', 'Đầu gối'),
  ankleFoot('ANKLE_FOOT', 'Cổ chân / bàn chân'),
  other('OTHER', 'Khác');

  const PainArea(this.apiValue, this.label);
  final String apiValue;
  final String label;

  static PainArea? fromApi(String value) {
    for (final area in values) {
      if (area.apiValue == value) return area;
    }
    return null;
  }
}

class ReadinessCheckin {
  const ReadinessCheckin({
    required this.id,
    required this.date,
    required this.energyLevel,
    required this.overallSoreness,
    required this.painLevel,
    required this.painAreas,
    required this.updatedAt,
    this.sleepHours,
    this.sleepQuality,
    this.stressLevel,
    this.availableMinutes,
    this.note,
  });

  factory ReadinessCheckin.fromJson(Map<String, dynamic> json) {
    final areas = (json['painAreas'] as List<dynamic>? ?? const [])
        .whereType<String>()
        .map(PainArea.fromApi)
        .whereType<PainArea>()
        .toSet();
    return ReadinessCheckin(
      id: (json['id'] as num?)?.toInt() ?? 0,
      date: DateTime.parse(json['checkinDate'] as String),
      sleepHours: (json['sleepHours'] as num?)?.toDouble(),
      sleepQuality: (json['sleepQuality'] as num?)?.toInt(),
      energyLevel: (json['energyLevel'] as num).toInt(),
      stressLevel: (json['stressLevel'] as num?)?.toInt(),
      overallSoreness: (json['overallSoreness'] as num).toInt(),
      painLevel: (json['painLevel'] as num).toInt(),
      painAreas: areas,
      availableMinutes: (json['availableMinutes'] as num?)?.toInt(),
      note: json['note'] as String?,
      updatedAt:
          DateTime.tryParse(json['updatedAt'] as String? ?? '') ??
          DateTime.now(),
    );
  }

  final int id;
  final DateTime date;
  final double? sleepHours;
  final int? sleepQuality;
  final int energyLevel;
  final int? stressLevel;
  final int overallSoreness;
  final int painLevel;
  final Set<PainArea> painAreas;
  final int? availableMinutes;
  final String? note;
  final DateTime updatedAt;

  bool get requiresSafetyPause => painLevel >= 7;
}

class ReadinessDraft {
  const ReadinessDraft({
    required this.energyLevel,
    required this.overallSoreness,
    required this.painLevel,
    this.painAreas = const {},
    this.availableMinutes,
  });

  final int energyLevel;
  final int overallSoreness;
  final int painLevel;
  final Set<PainArea> painAreas;
  final int? availableMinutes;

  Map<String, dynamic> toJson() => {
    'energyLevel': energyLevel,
    'overallSoreness': overallSoreness,
    'painLevel': painLevel,
    'painAreas': painAreas.map((area) => area.apiValue).toList(),
    if (availableMinutes != null) 'availableMinutes': availableMinutes,
  };
}
