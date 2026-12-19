import 'dart:async';

import 'package:flutter/gestures.dart';
import 'package:material_ui/material_ui.dart';

class RowSwipe extends StatefulWidget {
  const RowSwipe({
    super.key,
    this.iconStart = Icons.delete_outline_rounded,
    this.iconEnd = Icons.queue_play_next_rounded,
    this.corners = const BorderRadius.all(Radius.circular(40)),
    required this.onStart,
    required this.onEnd,
    required this.child,
  });
  final VoidCallback onStart;
  final VoidCallback? onEnd;
  final IconData iconStart, iconEnd;
  final BorderRadius corners;
  final Widget child;
  @override
  State<RowSwipe> createState() => _RowSwipeState();
}

class _RowSwipeState extends State<RowSwipe>
    with SingleTickerProviderStateMixin {
  late final motion = AnimationController.unbounded(vsync: this);
  Timer? wheel;
  bool? horizontal;
  void drag(double dx) {
    motion.value = (motion.value + dx / context.size!.width).clamp(
      -1.0,
      widget.onEnd == null ? 0.0 : 1.0,
    );
  }

  Future<void> finish({bool cancel = false}) async {
    if (motion.value == 0) return;
    final commit = !cancel && motion.value.abs() >= .4;
    // Keep a sliver inside the clip until the list commits the move. macOS
    // accessibility otherwise drops the focused row mid-animation.
    final end = commit ? motion.value.sign * .99 : 0.0;
    final action = end < 0 ? widget.onStart : widget.onEnd;
    if (!MediaQuery.disableAnimationsOf(context)) {
      try {
        await motion
            .animateTo(
              end,
              duration: const Duration(milliseconds: 155),
              curve: Curves.easeOutCubic,
            )
            .orCancel;
      } on TickerCanceled {
        return;
      }
    }
    if (!mounted) return;
    motion.value = 0;
    if (commit) action?.call();
  }

  @override
  void dispose() {
    wheel?.cancel();
    motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final reduced = MediaQuery.disableAnimationsOf(context);
    return Listener(
      onPointerDown: (_) {
        wheel?.cancel();
        horizontal = null;
        motion.stop();
      },
      onPointerSignal: (event) {
        if (event is! PointerScrollEvent) return;
        final delta = event.scrollDelta;
        horizontal ??= delta.dx.abs() > delta.dy.abs() * 1.35;
        if (horizontal!) {
          GestureBinding.instance.pointerSignalResolver.register(
            event,
            (_) => drag(-delta.dx),
          );
        }
        wheel?.cancel();
        wheel = Timer(const Duration(milliseconds: 170), () {
          if (horizontal == true) finish();
          horizontal = null;
        });
      },
      child: GestureDetector(
        dragStartBehavior: DragStartBehavior.down,
        onHorizontalDragStart: (_) {
          wheel?.cancel();
          horizontal = null;
          motion.stop();
        },
        onHorizontalDragUpdate: (event) => drag(event.delta.dx),
        onHorizontalDragCancel: () => finish(cancel: true),
        onHorizontalDragEnd: (_) => finish(),
        child: Semantics(
          container: true,
          explicitChildNodes: true,
          child: AnimatedBuilder(
            animation: motion,
            child: widget.child,
            builder: (_, child) {
              final remove = motion.value < 0;
              final armed = motion.value.abs() >= .4;
              return ClipRect(
                child: Stack(
                  children: [
                    Positioned.fill(
                      child: motion.value == 0
                          ? const SizedBox.shrink()
                          : ExcludeSemantics(
                              child: Container(
                                alignment: remove
                                    ? Alignment.centerRight
                                    : Alignment.centerLeft,
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 20,
                                ),
                                decoration: BoxDecoration(
                                  color: remove
                                      ? colors.errorContainer
                                      : colors.primaryContainer,
                                  borderRadius: widget.corners,
                                ),
                                child: AnimatedScale(
                                  duration: reduced
                                      ? Duration.zero
                                      : const Duration(milliseconds: 160),
                                  curve: Curves.easeOutBack,
                                  scale: armed ? 1.22 : .9,
                                  child: Icon(
                                    remove ? widget.iconStart : widget.iconEnd,
                                    color: remove
                                        ? colors.onErrorContainer
                                        : colors.onPrimaryContainer,
                                  ),
                                ),
                              ),
                            ),
                    ),
                    FractionalTranslation(
                      translation: Offset(motion.value, 0),
                      child: child,
                    ),
                  ],
                ),
              );
            },
          ),
        ),
      ),
    );
  }
}
