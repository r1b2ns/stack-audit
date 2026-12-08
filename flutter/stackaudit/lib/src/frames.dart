import 'dart:ui' show FrameTiming;

class FrameSummary {
  const FrameSummary({required this.total, required this.slowBuild, required this.slowRaster, required this.worstMs});

  factory FrameSummary.of(List<FrameTiming> timings, Duration budget) {
    var slowBuild = 0;
    var slowRaster = 0;
    var worst = Duration.zero;
    for (final timing in timings) {
      if (timing.buildDuration > budget) slowBuild++;
      if (timing.rasterDuration > budget) slowRaster++;
      if (timing.totalSpan > worst) worst = timing.totalSpan;
    }
    return FrameSummary(total: timings.length, slowBuild: slowBuild, slowRaster: slowRaster, worstMs: worst.inMilliseconds);
  }

  final int total;
  final int slowBuild;
  final int slowRaster;
  final int worstMs;

  Map<String, Object?> toMap() => {
        'total': total,
        'slowBuild': slowBuild,
        'slowRaster': slowRaster,
        'worstMs': worstMs,
      };
}
