import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

/// Desktop DetailOptions from Controls.kt. The popup follows its trigger and
/// the content gets a real width, so responsive controls can lay out normally.
Future<void> detailOptions(BuildContext context, Widget child) {
  final box = context.findRenderObject()! as RenderBox;
  final anchor = box.localToGlobal(Offset.zero) & box.size;
  final t = Theme.of(context);
  final reduce = MediaQuery.disableAnimationsOf(context);
  return showGeneralDialog<void>(
    context: context,
    barrierDismissible: true,
    barrierLabel: '关闭',
    barrierColor: Colors.transparent,
    transitionDuration: reduce
        ? Duration.zero
        : const Duration(milliseconds: 190),
    pageBuilder: (ctx, _, _) => CustomSingleChildLayout(
      delegate: _DetailPosition(anchor),
      child: Theme(data: t, child: child),
    ),
    transitionBuilder: (ctx, animation, _, child) {
      final eased = animation.drive(CurveTween(curve: Curves.easeOutCubic));
      return FadeTransition(
        opacity: eased,
        child: ScaleTransition(
          scale: eased.drive(Tween(begin: .94, end: 1.0)),
          alignment: Alignment(
            2 * anchor.right / MediaQuery.sizeOf(ctx).width - 1,
            2 * anchor.center.dy / MediaQuery.sizeOf(ctx).height - 1,
          ),
          child: child,
        ),
      );
    },
  );
}

class _DetailPosition extends SingleChildLayoutDelegate {
  const _DetailPosition(this.anchor);
  final Rect anchor;
  @override
  BoxConstraints getConstraintsForChild(BoxConstraints constraints) {
    final width = math.min(400.0, constraints.maxWidth - 16);
    return BoxConstraints(
      minWidth: width,
      maxWidth: width,
      maxHeight: constraints.maxHeight - 32,
    );
  }

  @override
  Offset getPositionForChild(Size size, Size childSize) {
    final below = size.height - anchor.bottom;
    final top = below >= childSize.height + 16 || below >= anchor.top
        ? anchor.bottom + 8
        : anchor.top - childSize.height - 8;
    return Offset(
      (anchor.right - childSize.width - 8).clamp(
        8,
        size.width - childSize.width - 8,
      ),
      top.clamp(8, size.height - childSize.height - 8),
    );
  }

  @override
  bool shouldRelayout(_DetailPosition old) => old.anchor != anchor;
}

class DetailOptions extends StatelessWidget {
  const DetailOptions(
    this.title, {
    super.key,
    this.confirm,
    required this.child,
  });
  final String title;
  final VoidCallback? confirm;
  final Widget child;
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context);
    return Material(
      elevation: 8,
      borderRadius: BorderRadius.circular(16),
      color: t.colorScheme.surfaceContainerHigh,
      clipBehavior: Clip.antiAlias,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Row(
              children: [
                Expanded(child: Text(title, style: t.textTheme.titleMedium)),
                TextButton(
                  onPressed: confirm ?? () => Navigator.pop(context),
                  child: Text(confirm == null ? '完成' : '确认'),
                ),
              ],
            ),
            Flexible(child: SingleChildScrollView(child: child)),
          ],
        ),
      ),
    );
  }
}
