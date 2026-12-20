import 'package:flutter/gestures.dart';
import 'package:material_ui/material_ui.dart';

/// Compose's SliderDefaults.Thumb halves its width on press, drag and focus.
/// Keep the Slider's gesture area and track geometry independent of that width.
class SliderFeedback extends StatefulWidget {
  const SliderFeedback({super.key, required this.child, this.height = 44});
  final Slider child;
  final double height;

  @override
  State<SliderFeedback> createState() => _SliderFeedbackState();
}

class _SliderFeedbackState extends State<SliderFeedback> {
  int? pointer;
  bool focused = false;

  void release(PointerEvent event) {
    if (mounted && event.pointer == pointer) setState(() => pointer = null);
  }

  @override
  Widget build(BuildContext context) {
    final enabled = widget.child.onChanged != null;
    final thin = enabled && (pointer != null || focused);
    return Focus(
      canRequestFocus: false,
      onFocusChange: (value) => setState(() => focused = value),
      child: Listener(
        onPointerDown: (event) {
          if (enabled && event.buttons == kPrimaryButton && pointer == null) {
            setState(() => pointer = event.pointer);
          }
        },
        onPointerUp: release,
        onPointerCancel: release,
        child: SliderTheme(
          data: SliderTheme.of(context).copyWith(
            overlayColor: Colors.transparent,
            thumbSize: WidgetStatePropertyAll(
              Size(thin ? 2 : 4, widget.height),
            ),
          ),
          child: widget.child,
        ),
      ),
    );
  }
}
