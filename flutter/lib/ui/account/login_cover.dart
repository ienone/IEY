import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../design/theme.dart';
import '../shell/workspace.dart';
import 'login.dart';

class GuestCollection extends StatelessWidget {
  const GuestCollection(this.title, {super.key});
  final String title;
  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final short =
          box.maxHeight <
          240 * math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
      return Padding(
        padding: EdgeInsets.only(
          left: PageInsets.gutter(context),
          right: PageInsets.gutter(context),
          bottom: PageInsets.bottom(context),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (short)
              SizedBox(
                height: 56,
                child: Align(
                  alignment: Alignment.centerLeft,
                  child: Text(
                    title,
                    style: Theme.of(context).textTheme.titleLarge,
                  ),
                ),
              ),
            Expanded(
              child: Center(
                child: SingleChildScrollView(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 520),
                    child: LoginCover(title: short ? null : title),
                  ),
                ),
              ),
            ),
          ],
        ),
      );
    },
  );
}

class LoginCover extends StatelessWidget {
  const LoginCover({super.key, this.title, this.subtitle});
  final String? title, subtitle;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    final session = Workspace.of(context).session;
    return Material(
      color: c.primaryContainer,
      borderRadius: BorderRadius.circular(28),
      clipBehavior: Clip.antiAlias,
      child: LayoutBuilder(
        builder: (context, box) {
          final width =
              box.maxWidth /
              math.max(1, MediaQuery.textScalerOf(context).scale(14) / 14);
          final roomy = width >= 390,
              record = width >= 244,
              narrow = width < 284;
          final top = title == null ? 16.0 : 24.0;
          return Stack(
            alignment: Alignment.centerLeft,
            children: [
              if (record)
                Positioned.fill(
                  left: narrow ? box.maxWidth * .26 : 36,
                  child: CustomPaint(painter: RecordLabel(c)),
                ),
              FractionallySizedBox(
                widthFactor: !record
                    ? 1
                    : narrow
                    ? 0.65
                    : .57,
                child: Padding(
                  padding: EdgeInsets.fromLTRB(
                    roomy ? 28 : 20,
                    top,
                    record ? 0 : 20,
                    top,
                  ),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: record
                        ? CrossAxisAlignment.start
                        : CrossAxisAlignment.center,
                    children: [
                      if (title != null) ...[
                        Semantics(
                          header: true,
                          child: Text(
                            title!,
                            style:
                                (roomy
                                        ? t.textTheme.headlineLarge
                                        : t.textTheme.titleLarge)
                                    ?.copyWith(
                                      fontWeight: FontWeight.bold,
                                      color: c.onPrimaryContainer,
                                    ),
                          ),
                        ),
                        if (subtitle != null) ...[
                          const SizedBox(height: 8),
                          Text(
                            subtitle!,
                            style: t.textTheme.bodyMedium?.copyWith(
                              color: c.onPrimaryContainer,
                            ),
                          ),
                        ],
                        const SizedBox(height: 20),
                      ],
                      FilledButton(
                        onPressed: () => login(context, session),
                        style: FilledButton.styleFrom(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 18,
                            vertical: 10,
                          ),
                          backgroundColor: c.onPrimaryContainer,
                          foregroundColor: c.primaryContainer,
                          overlayColor: Colors.transparent,
                        ),
                        child: const Text('登录网易云音乐'),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          );
        },
      ),
    );
  }
}

// About.kt draws the two-colour IEY mark directly on the vinyl label.
class RecordLabel extends CustomPainter {
  const RecordLabel(this.c);
  final ColorScheme c;
  @override
  void paint(Canvas canvas, Size size) {
    final center = Offset(size.width * .83, size.height * .5),
        radius = math.min(size.width * .265, size.height * .74);
    final vinyl = Color.lerp(const Color(0xff10121b), c.primaryContainer, .14)!;
    final sheen = Color.lerp(vinyl, c.onPrimaryContainer, .22)!;
    final paint = Paint()
      ..shader = SweepGradient(
        colors: [vinyl, sheen, vinyl, vinyl, sheen, vinyl, vinyl],
      ).createShader(Rect.fromCircle(center: center, radius: radius));
    canvas.drawCircle(center, radius, paint);
    paint
      ..shader = null
      ..style = PaintingStyle.stroke
      ..color = Colors.white.withValues(alpha: .12)
      ..strokeWidth = 1;
    for (int ring = 1; ring <= 6; ring++) {
      canvas.drawCircle(center, radius * (.5 + ring * .065), paint);
    }
    const mint = Color(0xff94f4de), gold = Color(0xffffd48d);
    canvas.drawCircle(
      center,
      radius * .475,
      paint
        ..style = PaintingStyle.fill
        ..color = mint,
    );
    canvas.drawCircle(
      center,
      radius * .46,
      paint..color = const Color(0xff104c5a),
    );
    final scale = radius / 72;
    Offset point(int x, int y) =>
        center + Offset((x - 56) * scale, (y - 52) * scale);
    paint
      ..strokeCap = StrokeCap.round
      ..strokeWidth = 7 * scale;
    void line(Color color, int x, int y, int endX, int endY) =>
        canvas.drawLine(point(x, y), point(endX, endY), paint..color = color);
    line(mint, 36, 50, 36, 65);
    line(mint, 49, 39, 49, 65);
    line(gold, 60, 45, 68, 56);
    line(gold, 68, 56, 76, 43);
    line(gold, 68, 56, 68, 65);
  }

  @override
  bool shouldRepaint(RecordLabel old) => c != old.c;
}
