class AiPersonalizationCenterData {
  const AiPersonalizationCenterData({
    required this.enabled,
    required this.completenessByPurpose,
    required this.features,
    required this.deepLinks,
  });

  final bool enabled;
  final Map<String, Map<String, dynamic>> completenessByPurpose;
  final Map<String, Map<String, dynamic>> features;
  final Map<String, String> deepLinks;
}
