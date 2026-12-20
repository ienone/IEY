import 'dart:math' as math;
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';

import '../../core/native.dart';

class LiveSpectrum extends StatefulWidget {
  const LiveSpectrum({super.key, this.radio = false, this.active = true});
  final bool radio, active;
  @override
  State<LiveSpectrum> createState() => _SpectrumState();
}

class _SpectrumState extends State<LiveSpectrum>
    with SingleTickerProviderStateMixin {
  final frame = _Bands();
  final samples = Uint8List(64);
  Duration last = Duration.zero;
  late final ticker = createTicker((now) {
    if (WidgetsBinding.instance.lifecycleState != AppLifecycleState.resumed) {
      return;
    }
    final elapsed = now - last;
    if (elapsed.inMilliseconds < (widget.radio ? 16 : 40)) return;
    last = now;
    frame.advance(
      readSpectrum(samples),
      (elapsed.inMicroseconds / 1e6).clamp(.005, .12),
      widget.radio,
    );
  });
  @override
  void didUpdateWidget(LiveSpectrum oldWidget) {
    super.didUpdateWidget(oldWidget);
    sync();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    sync();
  }

  void sync() {
    final enabled = widget.active && !MediaQuery.disableAnimationsOf(context);
    if (enabled && !ticker.isActive) {
      last = Duration.zero;
      ticker.start();
    } else if (!enabled && ticker.isActive) {
      ticker.stop();
      frame.reset();
    }
  }

  @override
  void dispose() {
    ticker.dispose();
    frame.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return RepaintBoundary(
      child: CustomPaint(
        size: const Size(204, 30),
        painter: _Bars(
          frame,
          widget.radio ? colors.tertiary : colors.primary,
          widget.radio,
        ),
      ),
    );
  }
}

// FmTile.kt groups the current FFT into 16 fixed bands. Each side mirrors the
// same frame. The faster rise, slower decay and falling peaks use elapsed time.
class _Bands extends ChangeNotifier {
  final levels = List.filled(16, 0.0), peaks = List.filled(16, 0.0);
  List<int> raw = const [];
  void reset() {
    raw = const [];
    levels.fillRange(0, 16, 0);
    peaks.fillRange(0, 16, 0);
    notifyListeners();
  }

  void advance(List<int> input, double dt, bool radio) {
    if (!radio) {
      raw = input;
      notifyListeners();
      return;
    }
    final rise = 1 - math.exp(-dt / .018);
    final fall = 1 - math.exp(-dt / .095);
    bool changed = false;
    for (int i = 0; i < levels.length; i++) {
      int magnitude = 0;
      final end = (i + 1) * input.length ~/ levels.length;
      for (int j = i * input.length ~/ levels.length; j < end; j++) {
        magnitude = math.max(magnitude, input[j]);
      }
      final target = math.pow(magnitude / 255, 1.4).toDouble();
      final prev = levels[i];
      final level = prev + (target - prev) * (target > prev ? rise : fall);
      levels[i] = (level - target).abs() < .002 ? target : level;
      final oldPeak = peaks[i];
      peaks[i] = math.max(levels[i], oldPeak - dt * 1.35);
      changed = changed || prev != levels[i] || oldPeak != peaks[i];
    }
    if (changed) notifyListeners();
  }
}

class _Bars extends CustomPainter {
  _Bars(this.frame, this.color, this.radio) : super(repaint: frame);
  final _Bands frame;
  final Color color;
  final bool radio;
  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty) return;
    final ink = Paint()..strokeCap = StrokeCap.round;
    if (!radio) {
      final bars = frame.raw;
      if (bars.isEmpty) return;
      final w = size.width / bars.length;
      ink
        ..color = color
        ..strokeWidth = w * .58;
      for (final (i, level) in bars.indexed) {
        final x = (i + .5) * w, y = size.height - 3;
        canvas.drawLine(
          Offset(x, y),
          Offset(x, y - (y - 3) * level / 255),
          ink,
        );
      }
      return;
    }
    final mid = size.width / 2, step = mid / frame.levels.length;
    final stroke = math.min(5.0, math.min(step * .7, size.height));
    final floor = size.height - stroke / 2, travel = size.height - stroke;
    for (final (i, level) in frame.levels.indexed) {
      final offset = step * (i + .5), top = floor - travel * level - .01;
      ink
        ..color = color.withValues(alpha: .45 + .55 * level)
        ..strokeWidth = stroke;
      canvas.drawLine(
        Offset(mid - offset, floor),
        Offset(mid - offset, top),
        ink,
      );
      canvas.drawLine(
        Offset(mid + offset, floor),
        Offset(mid + offset, top),
        ink,
      );
      if ((frame.peaks[i] - level) * travel > stroke) {
        final y = floor - travel * frame.peaks[i], half = stroke * .27;
        ink
          ..color = color.withValues(alpha: .62)
          ..strokeWidth = stroke * .38;
        canvas.drawLine(
          Offset(mid - offset - half, y),
          Offset(mid - offset + half, y),
          ink,
        );
        canvas.drawLine(
          Offset(mid + offset - half, y),
          Offset(mid + offset + half, y),
          ink,
        );
      }
    }
  }

  @override
  bool shouldRepaint(_Bars old) =>
      color != old.color || frame != old.frame || radio != old.radio;
}
