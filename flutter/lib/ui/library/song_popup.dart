import 'dart:math' as math;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

/// The same menu is opened at the pointer, the disclosure button or a
/// keyboard focused row. A short window scrolls the menu, never the song list.
Future<void> showSongPopup(
  BuildContext source, {
  Offset? at,
  double width = 248,
  required Widget child,
}) {
  final anchor = source.findRenderObject()! as RenderBox;
  final host =
      Navigator.of(source).overlay!.context.findRenderObject()! as RenderBox;
  final point = host.globalToLocal(
    at ??
        anchor.localToGlobal(
          Offset(math.max(0, anchor.size.width - 24), anchor.size.height),
        ),
  );
  final theme = Theme.of(source);
  final reduced = MediaQuery.disableAnimationsOf(source);
  // SongActions.kt uses the window, including when the caller is a narrow sidebar.
  final sheet = host.size.width < 600;
  final shape = sheet
      ? const BorderRadius.vertical(top: Radius.circular(28))
      : BorderRadius.circular(18);
  return showGeneralDialog<void>(
    context: source,
    useRootNavigator: false,
    barrierDismissible: true,
    barrierLabel: MaterialLocalizations.of(source).modalBarrierDismissLabel,
    barrierColor: sheet ? Colors.black38 : Colors.transparent,
    requestFocus: true,
    transitionDuration: reduced
        ? Duration.zero
        : const Duration(milliseconds: 155),
    pageBuilder: (context, animation, secondary) {
      final lower = point.dy > MediaQuery.sizeOf(context).height / 2;
      final progress = animation.drive(CurveTween(curve: Curves.easeOutCubic));
      final panel = Theme(
        data: theme,
        child: Material(
          color: sheet
              ? theme.colorScheme.surfaceContainer
              : theme.colorScheme.surfaceContainerHighest,
          elevation: sheet ? 0 : 8,
          clipBehavior: Clip.antiAlias,
          borderRadius: shape,
          child: Padding(
            padding: EdgeInsets.symmetric(
              horizontal: sheet ? 12 : 0,
              vertical: 8,
            ),
            child: child,
          ),
        ),
      );
      if (sheet) {
        return Align(
          alignment: Alignment.bottomCenter,
          child: SlideTransition(
            position: Tween(
              begin: const Offset(0, 1),
              end: Offset.zero,
            ).animate(progress),
            child: FractionallySizedBox(
              widthFactor: 1,
              child: SafeArea(top: false, child: panel),
            ),
          ),
        );
      }
      return CustomSingleChildLayout(
        delegate: _SongAnchor(point, width),
        child: FadeTransition(
          opacity: progress,
          child: ScaleTransition(
            scale: Tween(begin: .86, end: 1.0).animate(progress),
            alignment: Alignment(
              point.dx + width > MediaQuery.sizeOf(context).width ? 1 : -1,
              lower ? 1 : -1,
            ),
            child: panel,
          ),
        ),
      );
    },
  );
}

class _SongAnchor extends SingleChildLayoutDelegate {
  _SongAnchor(this.point, this.width);
  final double width;
  final Offset point;
  @override
  BoxConstraints getConstraintsForChild(BoxConstraints constraints) =>
      BoxConstraints.tightFor(width: width)
          .copyWith(maxHeight: math.max(64, constraints.maxHeight - 96));
  @override
  Offset getPositionForChild(Size size, Size childSize) {
    final right = size.width - childSize.width;
    final left = point.dx <= right ? point.dx : point.dx - childSize.width;
    final room = size.height - childSize.height;
    final top = point.dy + childSize.height <= size.height - 48
        ? point.dy
        : point.dy - childSize.height >= 48
        ? point.dy - childSize.height
        : room - 48;
    return Offset(
      left.clamp(0.0, math.max(0.0, right)),
      top.clamp(math.min(48.0, room / 2), math.max(room / 2, room - 48)),
    );
  }

  @override
  bool shouldRelayout(_SongAnchor old) =>
      point != old.point || width != old.width;
}

/// CMP SongMenuPages. The outgoing menu never sets the new page's height.
/// Preserve only the parent offset. Each submenu starts at the top.
class SongMenuPages extends StatefulWidget {
  const SongMenuPages({
    super.key,
    required this.page,
    required this.child,
    required this.back,
    required this.reduced,
  });
  final Enum page;
  final VoidCallback? back;
  final Widget child;
  final bool reduced;
  @override
  State<SongMenuPages> createState() => _MenuPagesState();
}

class _MenuPagesState extends State<SongMenuPages> {
  final bucket = PageStorageBucket();
  final scope = FocusScopeNode();
  @override
  void dispose() {
    scope.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(SongMenuPages old) {
    super.didUpdateWidget(old);
    if (old.page != widget.page) {
      scope.requestFocus();
    }
  }

  @override
  Widget build(BuildContext context) {
    const duration = Duration(milliseconds: 210);
    final current = widget.page;
    final parent = widget.back == null;
    final content = KeyedSubtree(
      key: ValueKey(current),
      child: SingleChildScrollView(
        key: parent ? const PageStorageKey('actions') : null,
        primary: false,
        child: widget.child,
      ),
    );
    void escape() =>
        widget.back == null ? Navigator.pop(context) : widget.back!();
    return CallbackShortcuts(
      bindings: {
        const SingleActivator(LogicalKeyboardKey.escape): escape,
        const SingleActivator(LogicalKeyboardKey.arrowDown): () =>
            scope.nextFocus(),
        const SingleActivator(LogicalKeyboardKey.arrowUp): () =>
            scope.previousFocus(),
        if (!parent)
          const SingleActivator(LogicalKeyboardKey.arrowLeft): escape,
      },
      child: FocusScope(
        node: scope,
        autofocus: true,
        child: PageStorage(
          bucket: bucket,
          child: ClipRect(
            child: widget.reduced
                ? content
                : AnimatedSize(
                    duration: duration,
                    curve: Curves.fastOutSlowIn,
                    alignment: Alignment.topCenter,
                    child: AnimatedSwitcher(
                      duration: duration,
                      reverseDuration: const Duration(milliseconds: 160),
                      layoutBuilder: (visible, leaving) => Stack(
                        alignment: Alignment.topLeft,
                        children: [
                          for (final old in leaving)
                            Positioned(
                              top: 0,
                              left: 0,
                              right: 0,
                              child: IgnorePointer(
                                child: ExcludeFocus(
                                  child: ExcludeSemantics(child: old),
                                ),
                              ),
                            ),
                          ?visible,
                        ],
                      ),
                      transitionBuilder: (child, animation) {
                        return AnimatedBuilder(
                          animation: animation,
                          child: child,
                          builder: (context, body) {
                            final entering = child.key == ValueKey(current);
                            final t = animation.value;
                            final alpha = entering
                                ? ((t * 210 - 45) / 150).clamp(0.0, 1.0)
                                : ((t * 160 - 60) / 100).clamp(0.0, 1.0);
                            final dir =
                                (parent ? -1.0 : 1.0) * (entering ? 1 : -1);
                            return FractionalTranslation(
                              translation: Offset(
                                dir *
                                    .2 *
                                    (1 - Curves.fastOutSlowIn.transform(t)),
                                0,
                              ),
                              child: Opacity(
                                opacity: Curves.fastOutSlowIn.transform(alpha),
                                child: body,
                              ),
                            );
                          },
                        );
                      },
                      child: content,
                    ),
                  ),
          ),
        ),
      ),
    );
  }
}
