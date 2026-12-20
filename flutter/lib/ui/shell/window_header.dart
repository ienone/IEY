import 'dart:async';

import 'package:flutter/gestures.dart';
import 'package:flutter/widgets.dart';

import '../../core/desktop_platform.dart';

class WindowHeader extends StatefulWidget {
  const WindowHeader({
    super.key,
    required this.platform,
    required this.back,
    this.forward,
  });

  final DesktopPlatform platform;
  static const height = 62.0;
  final VoidCallback back;
  final VoidCallback? forward;

  @override
  State<WindowHeader> createState() => _WindowHeaderState();
}

class _WindowHeaderState extends State<WindowHeader> {
  static const _threshold = 40.0;
  static const _wheelIdle = Duration(milliseconds: 250);

  Duration? _lastWheel;
  Offset _wheelPan = Offset.zero;
  bool _wheelHandled = false;
  bool _trackpadHandled = false;

  // A vertical gesture, pinch or rotation must never turn into page navigation.
  bool _pan(Offset distance) {
    if (distance.dy.abs() >= _threshold &&
        distance.dy.abs() >= distance.dx.abs()) {
      return true;
    }
    if (distance.dx.abs() < _threshold) return false;
    (distance.dx > 0 ? widget.back : widget.forward)?.call();
    return true;
  }

  void _scroll(PointerSignalEvent event) {
    if (event is! PointerScrollEvent) return;
    final last = _lastWheel;
    if (last == null || event.timeStamp - last > _wheelIdle) {
      _wheelPan = Offset.zero;
      _wheelHandled = false;
    }
    _lastWheel = event.timeStamp;
    if (_wheelHandled) return;
    // Wheel events describe the viewport, trackpad pans describe the fingers.
    _wheelPan -= event.scrollDelta;
    _wheelHandled = _pan(_wheelPan);
  }

  @override
  Widget build(BuildContext context) => Listener(
    behavior: HitTestBehavior.opaque,
    onPointerDown: (event) {
      if (event.kind == PointerDeviceKind.mouse &&
          event.buttons == kPrimaryMouseButton) {
        unawaited(widget.platform.titleBarPressed(event.timeStamp));
      }
    },
    onPointerSignal: _scroll,
    onPointerPanZoomStart: (_) => _trackpadHandled = false,
    onPointerPanZoomUpdate: (event) {
      if (_trackpadHandled) return;
      _trackpadHandled =
          event.scale != 1 || event.rotation != 0 || _pan(event.pan);
    },
  );
}
