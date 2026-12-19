import 'package:material_ui/material_ui.dart';

/// Bounds are relative to the list, so resizing or pinning the sidebar does
/// not detach a running transition from its origin.
class RowReveal {
  final host = GlobalKey();
  Rect? start;
  void capture(BuildContext row) {
    final target = host.currentContext?.findRenderObject() as RenderBox?;
    final box = row.findRenderObject() as RenderBox?;
    if (target == null || box == null || !box.attached || target.size.isEmpty) {
      return;
    }
    final point = box.localToGlobal(Offset.zero, ancestor: target);
    start = Rect.fromLTWH(
      point.dx / target.size.width,
      point.dy / target.size.height,
      box.size.width / target.size.width,
      box.size.height / target.size.height,
    );
  }
}

class PaneStack extends StatefulWidget {
  const PaneStack({
    super.key,
    required this.main,
    required this.detail,
    this.reveal,
    this.color,
  });
  final Widget main;
  final Widget? detail;
  final RowReveal? reveal;
  final Color? color;
  @override
  State<PaneStack> createState() => _PaneStackState();
}

class _PaneStackState extends State<PaneStack>
    with SingleTickerProviderStateMixin {
  late final AnimationController motion;
  @override
  void initState() {
    super.initState();
    last = widget.detail;
    motion =
        AnimationController(
          vsync: this,
          duration: const Duration(milliseconds: 270),
          value: widget.detail == null ? 0 : 1,
        )..addStatusListener((state) {
          if (state == AnimationStatus.dismissed) {
            last = null;
            widget.reveal?.start = null;
          }
        });
  }

  Widget? last;
  bool reduced = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    reduced = MediaQuery.disableAnimationsOf(context);
    if (reduced) motion.value = widget.detail == null ? 0 : 1;
  }

  @override
  void didUpdateWidget(PaneStack old) {
    super.didUpdateWidget(old);
    if (widget.detail != null) last = widget.detail;
    if ((old.detail == null) == (widget.detail == null)) return;
    if (reduced) {
      motion.value = widget.detail == null ? 0 : 1;
    } else if (widget.detail == null) {
      motion.reverse();
    } else {
      motion.forward();
    }
  }

  @override
  void dispose() {
    motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final surface = widget.color ?? colors.surfaceContainerLow;
    final mask = Color.lerp(surface, colors.surfaceContainerHighest, .55)!;
    final detail = last;
    return ClipRect(
      key: widget.reveal?.host,
      child: AnimatedBuilder(
        animation: motion,
        child: detail,
        builder: (_, child) {
          final start = widget.reveal?.start;
          final p =
              (start == null
                      ? Curves.easeInOutCubic
                      : const Cubic(.26, 0, .18, 1))
                  .transform(motion.value);
          final r = 1 - p;
          return Stack(
            fit: StackFit.expand,
            children: [
              if (p < 1)
                KeyedSubtree(
                  key: const ValueKey('list'),
                  child: ExcludeFocus(
                    excluding: widget.detail != null,
                    child: IgnorePointer(
                      ignoring: widget.detail != null,
                      child: FractionalTranslation(
                        translation: Offset(start == null ? -p : 0, 0),
                        child: widget.main,
                      ),
                    ),
                  ),
                ),
              if (child != null && p > 0)
                KeyedSubtree(
                  key: const ValueKey('detail'),
                  child: IgnorePointer(
                    ignoring: widget.detail == null,
                    child: FractionalTranslation(
                      translation: start != null
                          ? Offset(0, start.top * r)
                          : Offset(r, 0),
                      child: ClipRRect(
                        clipper: _Window(start, p),
                        child: Opacity(
                          opacity: (p * 6).clamp(0, 1),
                          child: ColoredBox(
                            color: surface,
                            child: Stack(
                              fit: StackFit.expand,
                              children: [
                                child,
                                if (start != null && p < .78)
                                  ColoredBox(
                                    color: mask.withValues(
                                      alpha: (1 - (p - .22) / .56).clamp(0, 1),
                                    ),
                                  ),
                              ],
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

class _Window extends CustomClipper<RRect> {
  const _Window(this.start, this.progress);
  final Rect? start;
  final double progress;
  @override
  RRect getClip(Size size) {
    final row = start;
    if (row == null || progress == 1) {
      return RRect.fromRectAndRadius(Offset.zero & size, Radius.zero);
    }
    final remaining = 1 - progress;
    final factor = remaining * remaining;
    return RRect.fromRectAndRadius(
      Rect.fromLTRB(
        size.width * row.left * factor,
        0,
        size.width * (1 - (1 - row.right) * factor),
        size.height * (progress + row.height * remaining),
      ),
      Radius.circular(20 * (remaining * 3).clamp(0, 1)),
    );
  }

  @override
  bool shouldReclip(_Window old) =>
      start != old.start || progress != old.progress;
}
