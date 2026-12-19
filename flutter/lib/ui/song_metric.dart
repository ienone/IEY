import 'package:material_ui/material_ui.dart';

/// SongActions.kt leaves room in the top-right stroke for the count. Keeping
/// the cutout transparent lets the same glyph work over a cover and a row.
class SongMetric extends StatelessWidget {
  const SongMetric({
    super.key,
    required this.label,
    required this.onTap,
    this.liked,
    this.count,
    this.player = false,
  });
  final bool? liked;
  final bool player;
  final String label;
  final int? count;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final color = liked == true
        ? (player ? colors.tertiary : colors.error)
        : player
        ? colors.onSurface
        : colors.onSurfaceVariant;
    final side = player ? 25.0 : 23.0;
    final icon = liked == null
        ? Icons.chat_bubble_outline_rounded
        : liked!
        ? Icons.favorite_rounded
        : Icons.favorite_border_rounded;
    final start = 6 + side * .715;
    return Tooltip(
      message: label,
      child: Semantics(
        label: label,
        button: true,
        toggled: liked,
        child: InkWell(
          onTap: onTap,
          borderRadius: BorderRadius.circular(12),
          child: SizedBox.square(
            dimension: 48,
            child: AnimatedSwitcher(
              duration: MediaQuery.disableAnimationsOf(context)
                  ? Duration.zero
                  : const Duration(milliseconds: 200),
              transitionBuilder: (child, animation) => ScaleTransition(
                scale: CurvedAnimation(
                  parent: animation,
                  curve: Curves.easeOutBack,
                  reverseCurve: Curves.easeIn,
                ),
                child: child,
              ),
              child: Stack(
                key: ValueKey(liked),
                fit: StackFit.expand,
                children: [
                  if (count == null)
                    Center(
                      child: Icon(icon, size: side, color: color),
                    )
                  else ...[
                    Positioned(
                      left: 6,
                      top: (48 - side) / 2,
                      width: side,
                      height: side,
                      child: CustomPaint(painter: _MetricPath(liked, color)),
                    ),
                    Positioned(
                      left: start,
                      right: 0,
                      top: 18 - side * .335,
                      height: 12,
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        alignment: Alignment.centerLeft,
                        child: Text(
                          compactCount(count!),
                          maxLines: 1,
                          softWrap: false,
                          style: TextStyle(
                            color: colors.onSurfaceVariant,
                            fontSize: 9,
                            height: 12 / 9,
                            fontWeight: FontWeight.normal,
                            letterSpacing: 0,
                          ),
                        ),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _MetricPath extends CustomPainter {
  const _MetricPath(this.liked, this.color);
  final bool? liked;
  final Color color;
  static final open = Path()
    ..moveTo(15.1, 3.8)
    ..quadraticBezierTo(13.5, 4.4, 12, 6.2)
    ..cubicTo(7.7, .7, 1.6, 3.7, 1.6, 9.3)
    ..cubicTo(1.6, 13.5, 5.7, 17.2, 11.3, 21.1)
    ..quadraticBezierTo(12, 21.6, 12.7, 21.1)
    ..cubicTo(17.5, 17.6, 21.7, 14.1, 22.3, 10.5);
  static final filled = Path()
    ..moveTo(12, 6.1)
    ..cubicTo(7.6, -.4, .8, 2.8, .8, 9.3)
    ..cubicTo(.8, 14.1, 5.4, 18.1, 11.1, 21.9)
    ..quadraticBezierTo(12, 22.5, 12.9, 21.9)
    ..cubicTo(17.5, 18.6, 22.3, 14.6, 22.8, 11.1)
    ..cubicTo(23, 9.8, 22.1, 9.5, 20.8, 9.5)
    ..cubicTo(17.4, 9.5, 16.2, 7.8, 16, 5.1)
    ..cubicTo(15.9, 3.1, 14.2, 3.4, 12, 6.1)
    ..close();
  static final comment = Path()
    ..moveTo(15, 3)
    ..lineTo(5, 3)
    ..quadraticBezierTo(2, 3, 2, 6)
    ..lineTo(2, 21.5)
    ..lineTo(6.5, 18)
    ..lineTo(19, 18)
    ..quadraticBezierTo(22, 18, 22, 15)
    ..lineTo(22, 10.5)
    ..moveTo(6.5, 9)
    ..lineTo(12, 9)
    ..moveTo(6.5, 13)
    ..lineTo(16, 13);
  @override
  void paint(Canvas canvas, Size size) {
    canvas.save();
    canvas.scale(size.width / 24);
    canvas.drawPath(
      liked == null
          ? comment
          : liked!
          ? filled
          : open,
      Paint()
        ..color = color
        ..style = liked == true ? PaintingStyle.fill : PaintingStyle.stroke
        ..strokeWidth = 1.55
        ..strokeCap = StrokeCap.round
        ..strokeJoin = StrokeJoin.round,
    );
    canvas.restore();
  }

  @override
  bool shouldRepaint(_MetricPath old) =>
      liked != old.liked || old.color != color;
}

String compactCount(int count) {
  if (count < 10000) return count.toString();
  final unit = count < 100000000 ? 10000 : 100000000;
  final whole = count ~/ unit;
  final tenth = (count % unit) * 10 ~/ unit;
  return '$whole${whole < 100 && tenth != 0 ? '.$tenth' : ''}${unit == 10000 ? '万' : '亿'}';
}
