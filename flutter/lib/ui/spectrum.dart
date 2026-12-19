import 'package:flutter/scheduler.dart';
import 'package:material_ui/material_ui.dart';

import '../core/native.dart';

class LiveSpectrum extends StatefulWidget {
  const LiveSpectrum({super.key});
  @override
  State<LiveSpectrum> createState() => LiveSpectrumState();
}

class LiveSpectrumState extends State<LiveSpectrum>
    with SingleTickerProviderStateMixin {
  final levels = ValueNotifier<List<int>>([]);
  Duration last = Duration.zero;
  late final Ticker ticker = createTicker((now) {
    if (now - last >= const Duration(milliseconds: 40) &&
        WidgetsBinding.instance.lifecycleState == AppLifecycleState.resumed) {
      last = now;
      levels.value = readSpectrum();
    }
  });
  @override
  void initState() {
    super.initState();
    ticker.start();
  }

  @override
  void dispose() {
    ticker.dispose();
    levels.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => RepaintBoundary(
    child: CustomPaint(
      size: const Size(204, 30),
      painter: _Bars(levels, Theme.of(context).colorScheme.primary),
    ),
  );
}

class _Bars extends CustomPainter {
  _Bars(this.levels, this.color) : super(repaint: levels);
  final ValueNotifier<List<int>> levels;
  final Color color;
  @override
  void paint(Canvas canvas, Size size) {
    final bars = levels.value;
    if (bars.isEmpty) return;
    final w = size.width / bars.length;
    final pen = Paint()
      ..color = color
      ..strokeWidth = w * .58
      ..strokeCap = StrokeCap.round;
    for (final (i, level) in bars.indexed) {
      final x = (i + .5) * w;
      final y = size.height - 3;
      canvas.drawLine(Offset(x, y), Offset(x, y - (y - 3) * level / 255), pen);
    }
  }

  @override
  bool shouldRepaint(_Bars old) => color != old.color || old.levels != levels;
}
