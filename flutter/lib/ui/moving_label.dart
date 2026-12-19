import 'dart:async';
import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

/// Marquee.kt: leave the line in place for semantics and layout. Only the
/// painted layer travels, so a hover never changes a tile's hit target.
class MovingLabel extends StatefulWidget {
  const MovingLabel(
    this.value, {
    super.key,
    this.style,
    this.maxLines = 1,
    this.hoverOnly = false,
    this.textAlign,
    this.enabled = true,
  });
  final String value;
  final TextStyle? style;
  final int maxLines;
  final bool hoverOnly, enabled;
  final TextAlign? textAlign;
  @override
  State<MovingLabel> createState() => _MovingLabelState();
}

class _MovingLabelState extends State<MovingLabel> {
  bool hover = false;
  @override
  Widget build(BuildContext context) {
    final text = Text(
      widget.value,
      style: widget.style,
      maxLines: widget.maxLines,
      textAlign: widget.textAlign,
      overflow: TextOverflow.ellipsis,
    );
    if (!widget.enabled ||
        MediaQuery.disableAnimationsOf(context) ||
        !TickerMode.valuesOf(context).enabled) {
      return text;
    }
    final child = widget.hoverOnly && !hover
        ? text
        : LayoutBuilder(
            builder: (context, box) {
              if (!box.hasBoundedWidth || box.maxWidth <= 0) return text;
              final style = DefaultTextStyle.of(context).style
                  .merge(widget.style);
              final painter = TextPainter(
                text: TextSpan(text: widget.value, style: style),
                textDirection: Directionality.of(context),
                textScaler: MediaQuery.textScalerOf(context),
                maxLines: widget.maxLines,
                ellipsis: '…',
              )..layout(maxWidth: box.maxWidth);
              final overflow = painter.didExceedMaxLines;
              painter.dispose();
              return overflow
                  ? _Marquee(
                      key: ValueKey((widget.value, box.maxWidth, style)),
                      value: widget.value.replaceAll('\n', ' '),
                      style: style,
                      preview: text,
                    )
                  : text;
            },
          );
    return widget.hoverOnly
        ? MouseRegion(
            onEnter: (_) => setState(() => hover = true),
            onExit: (_) => setState(() => hover = false),
            child: child,
          )
        : child;
  }
}

class _Marquee extends StatefulWidget {
  const _Marquee({
    required super.key,
    required this.value,
    required this.style,
    required this.preview,
  });
  final String value;
  final TextStyle style;
  final Widget preview;
  @override
  State<_Marquee> createState() => _MarqueeState();
}

class _MarqueeState extends State<_Marquee>
    with SingleTickerProviderStateMixin {
  late final motion = AnimationController(vsync: this);
  Timer? wait;
  late double distance;
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final painter = TextPainter(
      text: TextSpan(text: widget.value, style: widget.style),
      textDirection: Directionality.of(context),
      textScaler: MediaQuery.textScalerOf(context),
    )..layout();
    distance = painter.width + 36;
    painter.dispose();
    motion.duration = Duration(milliseconds: (distance * 1000 / 32).ceil());
    restart();
  }

  void restart() {
    wait?.cancel();
    motion.reset();
    wait = Timer(const Duration(milliseconds: 1500), () {
      if (mounted) {
        motion.forward().then((_) {
          if (mounted) restart();
        });
      }
    });
  }

  @override
  void dispose() {
    wait?.cancel();
    motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final line = SizedBox(
      width: distance,
      child: Text(
        widget.value,
        style: widget.style,
        softWrap: false,
        maxLines: 1,
      ),
    );
    return RepaintBoundary(
      child: AnimatedBuilder(
        animation: motion,
        child: Row(mainAxisSize: MainAxisSize.min, children: [line, line]),
        builder: (context, child) {
          final x = motion.value * distance;
          final alpha = (math.min(x, distance - x) / 6).clamp(0.0, 1.0);
          return Stack(
            clipBehavior: Clip.hardEdge,
            children: [
              Opacity(opacity: 1 - alpha, child: widget.preview),
              if (alpha > 0)
                Positioned.fill(
                  child: ExcludeSemantics(
                    child: Opacity(
                      opacity: alpha,
                      // OverflowBox is deeper than the Stack's positioned child.
                      // Clip the painted line itself, including the second copy.
                      child: ClipRect(
                        child: ShaderMask(
                          blendMode: BlendMode.dstIn,
                          shaderCallback: (bounds) {
                            final edge = math.min(.15, 10 / bounds.width);
                            return LinearGradient(
                              colors: const [
                                Colors.transparent,
                                Colors.black,
                                Colors.black,
                                Colors.transparent,
                              ],
                              stops: [0, edge, 1 - edge, 1],
                            ).createShader(bounds);
                          },
                          child: OverflowBox(
                            minWidth: 0,
                            maxWidth: double.infinity,
                            alignment: Alignment.centerLeft,
                            child: Transform.translate(
                              offset: Offset(-x, 0),
                              child: child,
                            ),
                          ),
                        ),
                      ),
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
