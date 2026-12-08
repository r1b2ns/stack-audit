import 'package:flutter/scheduler.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:stack_audit/stack_audit.dart';

FrameTiming timing({required int buildMs, required int rasterMs}) {
  const start = 1000000;
  final buildFinish = start + buildMs * 1000;
  final rasterFinish = buildFinish + rasterMs * 1000;
  return FrameTiming(
    vsyncStart: start,
    buildStart: start,
    buildFinish: buildFinish,
    rasterStart: buildFinish,
    rasterFinish: rasterFinish,
    rasterFinishWallTime: rasterFinish,
  );
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    StackAudit.resetForTesting();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(StackAudit.channel, (call) async {
      calls.add(call);
      return null;
    });
  });

  test('summary counts frames over the budget and keeps the worst span', () {
    final summary = FrameSummary.of([
      timing(buildMs: 4, rasterMs: 5),
      timing(buildMs: 20, rasterMs: 3),
      timing(buildMs: 6, rasterMs: 30),
    ], const Duration(milliseconds: 16));
    expect(summary.total, 3);
    expect(summary.slowBuild, 1);
    expect(summary.slowRaster, 1);
    expect(summary.worstMs, 36);
    expect(summary.toMap(), {'total': 3, 'slowBuild': 1, 'slowRaster': 1, 'worstMs': 36});
  });

  test('frame timings reach the channel after start', () async {
    await StackAudit.start();
    SchedulerBinding.instance.platformDispatcher.onReportTimings!([timing(buildMs: 25, rasterMs: 2)]);
    await Future<void>.delayed(Duration.zero);
    final frames = calls.where((call) => call.method == 'recordFrames').toList();
    expect(frames, hasLength(1));
    expect(frames.single.arguments, {'total': 1, 'slowBuild': 1, 'slowRaster': 0, 'worstMs': 27});
  });

  test('frames are not watched when capture is off', () async {
    await StackAudit.start(const StackAuditOptions(captureFrames: false));
    SchedulerBinding.instance.platformDispatcher.onReportTimings?.call([timing(buildMs: 25, rasterMs: 2)]);
    await Future<void>.delayed(Duration.zero);
    expect(calls.map((call) => call.method), ['start']);
  });

  test('empty batches and batches before start are dropped', () async {
    await StackAudit.recordFrames(const FrameSummary(total: 1, slowBuild: 0, slowRaster: 0, worstMs: 1));
    await StackAudit.start(const StackAuditOptions(captureFrames: false));
    await StackAudit.recordFrames(const FrameSummary(total: 0, slowBuild: 0, slowRaster: 0, worstMs: 0));
    expect(calls.map((call) => call.method), ['start']);
  });
}
