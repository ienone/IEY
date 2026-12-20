import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/account.dart';
import '../../core/catalog_search.dart';
import '../../core/native.dart';
import '../design/glyph.dart';
import '../design/iey_ink.dart';
import '../shell/workspace.dart';

final _url = RegExp(
  r'https?://(?:y\.)?music\.163\.com/(?:#/)?(?:m/)?(song|playlist|album|artist)(?:/(\d+)|/?\?([^\s#]+))',
  caseSensitive: false,
);
final _param = RegExp(r'(?:^|&)id=(\d+)(?=&|$|[^a-zA-Z0-9_.%-])');
Destination? musicLink(String text) {
  final match = _url.firstMatch(text);
  if (match == null) return null;
  final id =
      int.tryParse(match[2] ?? _param.firstMatch(match[3] ?? '')?[1] ?? '') ??
      0;
  if (id <= 0) return null;
  final kind = match[1]!.toLowerCase();
  return Destination(
    kind == 'song' ? 'single' : kind,
    const {
      'song': '歌曲',
      'album': '专辑',
      'artist': '歌手',
      'playlist': '歌单',
    }[kind]!,
    {'id': id},
  );
}

Future<void> copyLink(BuildContext context, String kind, int id) async {
  await Clipboard.setData(
    ClipboardData(text: 'https://music.163.com/$kind?id=$id'),
  );
  if (context.mounted) message(context, '已复制链接');
}

/// Pages.kt keeps the shortcut on the launcher, outside the text editor.
class SearchPill extends StatelessWidget {
  const SearchPill({super.key, required this.onTap});
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final ink = colors.onSurfaceVariant;
    return Material(
      shape: const StadiumBorder(),
      color: colors.surfaceContainerHigh,
      clipBehavior: Clip.antiAlias,
      child: IeyInk(
        onTap: onTap,
        child: Container(
          height: 48,
          padding: const EdgeInsets.symmetric(horizontal: 16),
          child: Row(
            spacing: 10,
            children: [
              Icon(Glyph.search, size: 20, color: ink),
              Expanded(
                child: Text(
                  '搜索音乐',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.bodyLarge?.copyWith(color: ink),
                ),
              ),
              Text(
                Theme.of(context).platform == TargetPlatform.macOS
                    ? '⌘ K'
                    : 'Ctrl K',
                style: theme.textTheme.labelMedium?.copyWith(color: ink),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Search.kt keeps the editor alive across query and facet changes. In
/// particular, never write a composing edit back into TextEditingController.
class SearchInput extends StatefulWidget {
  const SearchInput({
    super.key,
    required this.controller,
    required this.focus,
    required this.submit,
    required this.changed,
    required this.visit,
  });
  final TextEditingController controller;
  final FocusNode focus;
  final ValueChanged<String> submit, changed;
  final SearchVisit visit;
  @override
  State<SearchInput> createState() => _SearchInputState();
}

class _SearchInputState extends State<SearchInput> {
  final overlay = OverlayPortalController();
  final scroll = ScrollController();
  Timer? timer;
  String query = '';
  List<String> terms = const [];
  int selected = -1;
  bool dismissed = false;
  bool get composing => !widget.controller.value.composing.isCollapsed;
  bool get expanded =>
      widget.focus.hasFocus && !dismissed && !composing && terms.isNotEmpty;
  @override
  void initState() {
    super.initState();
    widget.controller.addListener(update);
    widget.focus.addListener(focusChanged);
    FocusManager.instance.addEarlyKeyEventHandler(keyEvent);
  }

  @override
  void dispose() {
    timer?.cancel();
    widget.controller.removeListener(update);
    widget.focus.removeListener(focusChanged);
    FocusManager.instance.removeEarlyKeyEventHandler(keyEvent);
    scroll.dispose();
    super.dispose();
  }

  void focusChanged() {
    dismissed = false;
    selected = -1;
    if (widget.focus.hasFocus) {
      update(refresh: true);
    } else {
      timer?.cancel();
      terms = const [];
      sync();
    }
  }

  void sync() {
    if (!mounted) return;
    if (expanded != overlay.isShowing) {
      if (expanded) {
        overlay.show();
      } else {
        overlay.hide();
      }
    }
    setState(() {});
  }

  void update({bool refresh = false}) {
    if (!widget.focus.hasFocus) return;
    final text = widget.controller.text.trim();
    if (!refresh && text == query) {
      sync();
      return;
    }
    timer?.cancel();
    query = text;
    terms = const [];
    selected = -1;
    dismissed = false;
    sync();
    if (text.isEmpty || text.contains('://') || musicLink(text) != null) return;
    timer = Timer(const Duration(milliseconds: 250), () async {
      try {
        final rows = await library('terms', {'query': text}) as List;
        if (!mounted || !widget.focus.hasFocus || text != query || dismissed) {
          return;
        }
        terms = rows
            .cast<String>()
            .map((s) => s.trim())
            .where((s) => s.isNotEmpty && s != query)
            .toSet()
            .take(6)
            .toList();
        sync();
      } on MusicError {
        // Suggestions are optional. The active result page handles its errors.
      }
    });
  }

  KeyEventResult keyEvent(KeyEvent event) {
    if (!widget.focus.hasFocus || composing || event is KeyUpEvent) {
      return KeyEventResult.ignored;
    }
    final keyboard = HardwareKeyboard.instance;
    if (keyboard.isShiftPressed ||
        keyboard.isControlPressed ||
        keyboard.isAltPressed ||
        keyboard.isMetaPressed) {
      return KeyEventResult.ignored;
    }
    final key = event.logicalKey;
    if (key == LogicalKeyboardKey.escape) {
      if (expanded) {
        dismissed = true;
        sync();
      } else {
        widget.focus.unfocus();
      }
      return KeyEventResult.handled;
    }
    if (!expanded) return KeyEventResult.ignored;
    if (key == LogicalKeyboardKey.arrowDown ||
        key == LogicalKeyboardKey.arrowUp) {
      selected = key == LogicalKeyboardKey.arrowDown
          ? (selected + 1) % terms.length
          : selected <= 0
          ? terms.length - 1
          : selected - 1;
      if (scroll.hasClients) {
        final top = 8 + selected * 48.0;
        final position = scroll.position;
        if (top < scroll.offset) scroll.jumpTo(top);
        if (top + 48 > scroll.offset + position.viewportDimension) {
          scroll.jumpTo(top + 48 - position.viewportDimension);
        }
      }
      sync();
      return KeyEventResult.handled;
    }
    if (selected >= 0 &&
        (key == LogicalKeyboardKey.enter ||
            key == LogicalKeyboardKey.numpadEnter)) {
      commit(terms[selected]);
      return KeyEventResult.handled;
    }
    return KeyEventResult.ignored;
  }

  void commit(String text) {
    if (composing) return;
    widget.submit(text);
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final body = theme.textTheme.bodyLarge!;
    return OverlayPortal.overlayChildLayoutBuilder(
      controller: overlay,
      overlayChildBuilder: (context, layout) {
        final position = MatrixUtils.transformPoint(
          layout.childPaintTransform,
          Offset(0, layout.childSize.height - 1),
        );
        return Positioned(
          left: position.dx,
          top: position.dy,
          width: layout.childSize.width,
          child: TextFieldTapRegion(
            child: Material(
              color: colors.surfaceContainerHigh,
              borderRadius: const BorderRadius.vertical(
                bottom: Radius.circular(24),
              ),
              clipBehavior: Clip.antiAlias,
              child: ConstrainedBox(
                constraints: BoxConstraints(
                  maxHeight: (layout.overlaySize.height - position.dy - 16)
                      .clamp(0.0, 336.0),
                ),
                child: ListView.builder(
                  shrinkWrap: true,
                  primary: false,
                  controller: scroll,
                  padding: const EdgeInsets.symmetric(
                    horizontal: 6,
                    vertical: 8,
                  ),
                  itemExtent: 48,
                  itemCount: terms.length,
                  itemBuilder: (context, i) => Semantics(
                    selected: i == selected,
                    child: Material(
                      animationDuration: Duration.zero,
                      color: i == selected
                          ? colors.secondaryContainer
                          : colors.surfaceContainerHigh,
                      borderRadius: BorderRadius.circular(16),
                      clipBehavior: Clip.antiAlias,
                      child: IeyInk(
                        onTap: () => commit(terms[i]),
                        child: Padding(
                          padding: const EdgeInsets.only(left: 10, right: 16),
                          child: Row(
                            spacing: 10,
                            children: [
                              Icon(
                                Glyph.search,
                                size: 20,
                                color: i == selected
                                    ? colors.onSecondaryContainer
                                    : colors.onSurfaceVariant,
                              ),
                              Expanded(
                                child: Text(
                                  terms[i],
                                  style: body.copyWith(
                                    color: i == selected
                                        ? colors.onSecondaryContainer
                                        : colors.onSurface,
                                  ),
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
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
            ),
          ),
        );
      },
      child: ListenableBuilder(
        listenable: Listenable.merge([widget.controller, widget.visit]),
        builder: (_, child) {
          final facet = widget.visit.facet;
          return SearchBar(
            controller: widget.controller,
            focusNode: widget.focus,
            constraints: const BoxConstraints(minHeight: 48, maxHeight: 48),
            elevation: const WidgetStatePropertyAll(0),
            shape: WidgetStatePropertyAll(
              RoundedRectangleBorder(
                borderRadius: BorderRadius.vertical(
                  top: const Radius.circular(25),
                  bottom: Radius.circular(expanded ? 0 : 25),
                ),
              ),
            ),
            backgroundColor: WidgetStatePropertyAll(
              colors.surfaceContainerHigh,
            ),
            textStyle: WidgetStatePropertyAll(
              body.copyWith(color: colors.onSurface),
            ),
            hintStyle: WidgetStatePropertyAll(
              body.copyWith(color: colors.onSurfaceVariant),
            ),
            leading: Padding(
              padding: const EdgeInsets.only(left: 8),
              child: Icon(Glyph.search, size: 20, color: colors.primary),
            ),
            hintText: facet == 'all' ? '搜索音乐' : '搜索${searchFacets[facet]}',
            textInputAction: TextInputAction.search,
            onChanged: widget.changed,
            onSubmitted: commit,
            trailing: [
              if (widget.controller.text.isNotEmpty)
                QuietIconButton(
                  iconSize: 20,
                  tooltip: '清除搜索词',
                  onPressed: () {
                    widget.controller.clear();
                    widget.changed('');
                    widget.focus.requestFocus();
                  },
                  icon: const Icon(Glyph.close),
                ),
            ],
          );
        },
      ),
    );
  }
}
