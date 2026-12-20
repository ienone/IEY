import 'package:material_ui/material_ui.dart';

import '../../core/catalog.dart';
import '../../core/preferences.dart';
import '../library/song_popup.dart';

const qualities = {
  'standard': '标准',
  'higher': '较高',
  'exhigh': '极高',
  'lossless': '无损',
  'hires': 'Hi-Res',
  'jyeffect': '高清环绕声',
  'sky': '沉浸环绕声',
  'vivid': '臻音',
  'jymaster': '超清母带',
};

Future<void> adjustLyrics(BuildContext context, Track song) {
  final p = Prefs.of(context);
  return showSongPopup(
    context,
    width: 236,
    child: ListenableBuilder(
      listenable: p,
      builder: (context, _) {
        // IEY stores the amount added to the playhead, so a positive
        // correction advances the lyric even though its cue occurs earlier.
        final offset = p.offset(song);
        final label = offset == 0
            ? '原始时间'
            : '${offset > 0 ? '提前' : '延后'} ${offset.abs()} ms';
        return Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(
                label,
                style: Theme.of(context).textTheme.titleMedium,
              ),
            ),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 8),
              child: Row(
                children: [
                  Expanded(
                    child: TextButton(
                      onPressed: offset >= 15000
                          ? null
                          : () => p.adjust(
                              song,
                              (offset + 200).clamp(-15000, 15000),
                            ),
                      child: const Text('提前'),
                    ),
                  ),
                  Expanded(
                    child: TextButton(
                      onPressed: offset == 0 ? null : () => p.adjust(song, 0),
                      child: const Text('重置'),
                    ),
                  ),
                  Expanded(
                    child: TextButton(
                      onPressed: offset <= -15000
                          ? null
                          : () => p.adjust(
                              song,
                              (offset - 200).clamp(-15000, 15000),
                            ),
                      child: const Text('延后'),
                    ),
                  ),
                ],
              ),
            ),
          ],
        );
      },
    ),
  );
}
