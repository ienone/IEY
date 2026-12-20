import 'package:material_ui/material_ui.dart';

import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../design/iey_menu.dart';

// CommentEmoticons.kt keeps the NetEase tokens in drafts and on the wire.
const emoticons = <String, String>{
  '大笑': '😄',
  '可爱': '😊',
  '憨笑': '😁',
  '色': '😍',
  '亲亲': '😘',
  '惊恐': '😱',
  '流泪': '😢',
  '亲': '😚',
  '呆': '😶',
  '哀伤': '😔',
  '呲牙': '😬',
  '吐舌': '😛',
  '撇嘴': '😒',
  '怒': '😠',
  '奸笑': '😏',
  '汗': '😓',
  '痛苦': '😣',
  '惶恐': '😨',
  '生病': '🤒',
  '口罩': '😷',
  '大哭': '😭',
  '晕': '😵',
  '发怒': '🤬',
  '开心': '😃',
  '鬼脸': '😜',
  '皱眉': '😖',
  '流感': '🤧',
  '爱心': '❤️',
  '心碎': '💔',
  '钟情': '💘',
  '星星': '⭐',
  '生气': '😤',
  '便便': '💩',
  '强': '👍',
  '弱': '👎',
  '拜': '🙏',
  '牵手': '🤝',
  '跳舞': '💃',
  '禁止': '🚫',
  '这边': '👉',
  '爱意': '💞',
  '示爱': '🌹',
  '嘴唇': '💋',
  '狗': '🐶',
  '猫': '🐱',
  '猪': '🐷',
  '兔子': '🐰',
  '小鸡': '🐥',
  '公鸡': '🐓',
  '幽灵': '👻',
  '圣诞': '🎄',
  '外星': '👽',
  '钻石': '💎',
  '礼物': '🎁',
  '男孩': '👦',
  '女孩': '👧',
  '蛋糕': '🎂',
  '18': '🔞',
  '圈': '⭕',
  '叉': '❌',
};

final _token = RegExp(r'\[([^\[\]\r\n]{1,16})\]');
String displayMessage(String raw) => !raw.contains('[')
    ? raw
    : raw.replaceAllMapped(_token, (m) => emoticons[m[1]] ?? m[0]!);

class EmoticonButton extends StatefulWidget {
  const EmoticonButton({
    super.key,
    required this.input,
    required this.focus,
    required this.change,
    required this.enabled,
  });
  final TextEditingController input;
  final FocusNode focus;
  final ValueChanged<String> change;
  final bool enabled;
  @override
  State<EmoticonButton> createState() => _EmoticonState();
}

class _EmoticonState extends State<EmoticonButton> {
  final menu = IeyMenuController();
  @override
  Widget build(BuildContext context) {
    final EmoticonButton(:input, :focus, :change, :enabled) = widget;
    return IeyMenuAnchor(
      controller: menu,
      builder: (context, controller, _) => QuietIconButton(
        tooltip: '表情',
        onPressed: enabled
            ? (controller.isOpen ? controller.close : controller.open)
            : null,
        icon: const Icon(Glyph.mood, size: 22),
      ),
      menuChildren: [
        SizedBox(
          width: 264,
          height: 232,
          child: SingleChildScrollView(
            child: Wrap(
              children: [
                for (final item in emoticons.entries)
                  Builder(
                    builder: (context) => SizedBox.square(
                      dimension: 44,
                      child: QuietIconButton(
                        tooltip: item.key,
                        size: 44,
                        onPressed: () {
                          final token = '[${item.key}]';
                          final selection = input.selection;
                          final range = selection.isValid
                              ? selection
                              : TextSelection.collapsed(
                                  offset: input.text.length,
                                );
                          input.value = TextEditingValue(
                            text: input.text.replaceRange(
                              range.start,
                              range.end,
                              token,
                            ),
                            selection: TextSelection.collapsed(
                              offset: range.start + token.length,
                            ),
                          );
                          change(input.text);
                          menu.close();
                          focus.requestFocus();
                        },
                        icon: Text(
                          item.value,
                          style: const TextStyle(fontSize: 24),
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}
