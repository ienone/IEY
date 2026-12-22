import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/preferences.dart';
import '../design/slider_feedback.dart';

class CustomColorPicker extends StatefulWidget {
  const CustomColorPicker({
    super.key,
    required this.start,
    required this.close,
  });
  final Color start;
  final VoidCallback close;
  @override
  State<CustomColorPicker> createState() => _PickerState();
}

class _PickerState extends State<CustomColorPicker> {
  late HSVColor hsv = HSVColor.fromColor(widget.start);
  String get hex => (hsv.toColor().toARGB32() & 0xffffff)
      .toRadixString(16)
      .padLeft(6, '0')
      .toUpperCase();
  late final field = TextEditingController(text: hex);
  final focus = FocusNode();
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) {
        Scrollable.ensureVisible(
          context,
          duration: MediaQuery.disableAnimationsOf(context)
              ? Duration.zero
              : const Duration(milliseconds: 210),
          curve: Curves.easeOut,
          alignmentPolicy: ScrollPositionAlignmentPolicy.keepVisibleAtEnd,
        );
      }
    });
  }

  @override
  void dispose() {
    focus.dispose();
    field.dispose();
    super.dispose();
  }

  void pick(HSVColor color) {
    setState(() {
      hsv = color;
      field.value = TextEditingValue(
        text: hex,
        selection: const TextSelection.collapsed(offset: 6),
      );
    });
  }

  @override
  Widget build(BuildContext context) {
    final prefs = Prefs.of(context);
    final actions = Row(
      mainAxisSize: MainAxisSize.min,
      spacing: 8,
      children: [
        TextButton(onPressed: widget.close, child: const Text('取消')),
        FilledButton(
          onPressed: field.text.length != 6
              ? null
              : () {
                  final seed = hsv.toColor().toARGB32();
                  prefs.update({
                    'customSeed': seed,
                    PreferenceFlag.useCustom.name: true,
                    'seed': seed,
                  });
                  widget.close();
                },
          child: const Text('应用'),
        ),
      ],
    );
    final editor = Row(
      spacing: 10,
      children: [
        CircleAvatar(backgroundColor: hsv.toColor(), radius: 16),
        Expanded(
          child: TextField(
            controller: field,
            inputFormatters: [
              FilteringTextInputFormatter.allow(RegExp('[0-9a-fA-F]')),
              LengthLimitingTextInputFormatter(6),
            ],
            onChanged: (text) => setState(() {
              if (text.length == 6) {
                hsv = HSVColor.fromColor(
                  Color(int.parse(text, radix: 16) | 0xff000000),
                );
              }
            }),
            decoration: const InputDecoration(
              border: OutlineInputBorder(),
              prefixText: '#',
              labelText: 'HEX',
            ),
          ),
        ),
      ],
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
      child: Column(
        spacing: 6,
        children: [
          Focus(
            focusNode: focus,
            onKeyEvent: (_, event) {
              if (event is KeyUpEvent) return KeyEventResult.ignored;
              final step = HardwareKeyboard.instance.isShiftPressed ? .1 : .01;
              final delta = switch (event.logicalKey) {
                LogicalKeyboardKey.arrowLeft => Offset(-step, 0),
                LogicalKeyboardKey.arrowRight => Offset(step, 0),
                LogicalKeyboardKey.arrowUp => Offset(0, step),
                LogicalKeyboardKey.arrowDown => Offset(0, -step),
                _ => null,
              };
              if (delta == null) return KeyEventResult.ignored;
              pick(
                hsv
                    .withSaturation((hsv.saturation + delta.dx).clamp(0, 1))
                    .withValue((hsv.value + delta.dy).clamp(0, 1)),
              );
              return KeyEventResult.handled;
            },
            child: Semantics(
              label: '饱和度和明度',
              value:
                  '饱和度 ${(hsv.saturation * 100).round()}%，明度 ${(hsv.value * 100).round()}%',
              child: LayoutBuilder(
                builder: (_, box) {
                  void set(Offset position) {
                    focus.requestFocus();
                    pick(
                      hsv
                          .withSaturation(
                            (position.dx / box.maxWidth).clamp(0, 1),
                          )
                          .withValue((1 - position.dy / 132).clamp(0, 1)),
                    );
                  }

                  return MouseRegion(
                    cursor: SystemMouseCursors.precise,
                    child: GestureDetector(
                      onTapDown: (e) => set(e.localPosition),
                      onPanUpdate: (e) => set(e.localPosition),
                      child: ClipRRect(
                        borderRadius: BorderRadius.circular(14),
                        child: SizedBox(
                          height: 132,
                          child: Stack(
                            fit: StackFit.expand,
                            children: [
                              DecoratedBox(
                                decoration: BoxDecoration(
                                  gradient: LinearGradient(
                                    colors: [
                                      Colors.white,
                                      HSVColor.fromAHSV(
                                        1,
                                        hsv.hue,
                                        1,
                                        1,
                                      ).toColor(),
                                    ],
                                  ),
                                ),
                              ),
                              const DecoratedBox(
                                decoration: BoxDecoration(
                                  gradient: LinearGradient(
                                    begin: Alignment.topCenter,
                                    end: Alignment.bottomCenter,
                                    colors: [Colors.transparent, Colors.black],
                                  ),
                                ),
                              ),
                              Positioned(
                                left: box.maxWidth * hsv.saturation - 10,
                                top: 132 * (1 - hsv.value) - 10,
                                width: 20,
                                height: 20,
                                child: DecoratedBox(
                                  decoration: BoxDecoration(
                                    shape: BoxShape.circle,
                                    border: Border.all(
                                      color: Colors.white,
                                      width: 2,
                                    ),
                                    boxShadow: const [
                                      BoxShadow(
                                        color: Colors.black54,
                                        blurRadius: 3,
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  );
                },
              ),
            ),
          ),
          Semantics(
            label: '色相',
            child: Stack(
              alignment: Alignment.center,
              children: [
                Container(
                  height: 20,
                  margin: const EdgeInsets.symmetric(horizontal: 10),
                  decoration: BoxDecoration(
                    borderRadius: BorderRadius.circular(10),
                    gradient: LinearGradient(
                      colors: [
                        for (int i = 0; i <= 6; i++)
                          HSVColor.fromAHSV(1, i * 60, 1, 1).toColor(),
                      ],
                    ),
                  ),
                ),
                SliderFeedback(
                  child: Slider(
                    value: hsv.hue,
                    max: 360,
                    activeColor: Colors.transparent,
                    inactiveColor: Colors.transparent,
                    thumbColor: Theme.of(context).colorScheme.primary,
                    onChanged: (v) => pick(hsv.withHue(v)),
                  ),
                ),
              ],
            ),
          ),
          LayoutBuilder(
            builder: (_, b) => b.maxWidth > 340
                ? Row(
                    spacing: 10,
                    children: [
                      Expanded(child: editor),
                      actions,
                    ],
                  )
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.end,
                    children: [editor, actions],
                  ),
          ),
        ],
      ),
    );
  }
}
