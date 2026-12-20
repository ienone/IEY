import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../core/player.dart';
import 'actions.dart';
import 'action_button.dart';
import 'song_popup.dart';
import 'design.dart';
import 'login.dart';
import 'moving_label.dart';
import 'spectrum.dart';
import 'transport.dart';
import 'workspace.dart';

class RadioShelf extends StatefulWidget {
  const RadioShelf({super.key, required this.height});
  final double height;
  @override
  State<RadioShelf> createState() => _RadioState();
}

class _RadioState extends State<RadioShelf> {
  late PersonalRadio radio;
  @override
  void initState() {
    super.initState();
    radio = context.getInheritedWidgetOfExactType<Workspace>()!.player.radio;
    radio.prepare();
  }

  @override
  Widget build(BuildContext context) {
    final w = Workspace.of(context);
    final player = w.player;
    final session = w.session;
    final guest = session.id == null;
    final scale = math.max(
      1.0,
      MediaQuery.textScalerOf(context).scale(14) / 14,
    );
    Future<void> advance({bool discard = false}) async {
      if (discard && guest) {
        login(context, session);
        return;
      }
      await perform(context, () => radio.advance(session, discard: discard));
      if (context.mounted && radio.error != null) {
        message(context, radio.error!);
      }
    }

    return Column(
      spacing: 6,
      children: [
        SizedBox(
          height: 52,
          child: Row(
            children: [
              Expanded(
                child: Text(
                  '私人 FM',
                  style: Theme.of(context).textTheme.titleLarge,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              TextButton.icon(
                onPressed: () =>
                    guest ? login(context, session) : w.go('likes', '我喜欢的音乐'),
                icon: const Icon(Icons.favorite_rounded, size: 18),
                label: const Text('我喜欢的音乐'),
              ),
            ],
          ),
        ),
        SizedBox(
          height: math.max(194, widget.height),
          child: ListenableBuilder(
            listenable: radio,
            builder: (context, _) {
              final song = radio.song;
              final playing = radio.active && player.playing;
              final disabled = radio.loading || player.roomSelect != null;
              if (song == null && !radio.loading) {
                return Notice(
                  radio.error ?? '暂无 FM 曲目',
                  action: '重试',
                  onTap: radio.prepare,
                );
              }
              return CoverTheme(
                url: song?.cover,
                child: Builder(
                  builder: (context) {
                    final theme = Theme.of(context);
                    final c = theme.colorScheme;
                    return GestureDetector(
                      onSecondaryTapUp: song == null
                          ? null
                          : (event) => SongActions(
                              song: song,
                              origin: SongMenuOrigin.radio,
                            ).show(context, at: event.globalPosition),
                      child: Material(
                        color: c.secondaryContainer,
                        borderRadius: BorderRadius.circular(20),
                        clipBehavior: Clip.antiAlias,
                        child: Padding(
                          padding: const EdgeInsets.fromLTRB(18, 8, 12, 12),
                          child: Stack(
                            children: [
                              Align(
                                alignment: Alignment.topRight,
                                child: PlaybackToggle(
                                  radio: true,
                                  playing: playing,
                                  toggle: song == null || disabled
                                      ? null
                                      : radio.toggle,
                                  busy: radio.active && player.busy,
                                ),
                              ),
                              Column(
                                mainAxisAlignment:
                                    MainAxisAlignment.spaceBetween,
                                children: [
                                  const SizedBox(height: 20),
                                  Flexible(
                                    child: Padding(
                                      padding: const EdgeInsets.only(right: 76),
                                      child: LayoutBuilder(
                                        builder: (context, b) {
                                          final cover = math.min(
                                            (90 / scale).clamp(48.0, 90.0),
                                            b.maxWidth * .45,
                                          );
                                          final lines =
                                              (b.maxHeight >= 96 * scale &&
                                                  b.maxWidth > 164)
                                              ? 2
                                              : 1;
                                          return Row(
                                            spacing: 14,
                                            children: [
                                              if (song != null)
                                                Artwork(
                                                  song.cover,
                                                  size: cover,
                                                  radius: 16,
                                                ),
                                              Expanded(
                                                child: Column(
                                                  mainAxisSize:
                                                      MainAxisSize.min,
                                                  crossAxisAlignment:
                                                      CrossAxisAlignment.start,
                                                  spacing: 3,
                                                  children: [
                                                    MovingLabel(
                                                      song?.title ?? '正在调频',
                                                      maxLines: lines,
                                                      style: theme
                                                          .textTheme
                                                          .titleLarge
                                                          ?.copyWith(
                                                            color: c
                                                                .onSecondaryContainer,
                                                          ),
                                                    ),
                                                    if (song != null)
                                                      MovingLabel(
                                                        song.artist,
                                                        maxLines: lines,
                                                        style: theme
                                                            .textTheme
                                                            .bodyMedium
                                                            ?.copyWith(
                                                              color: c
                                                                  .onSecondaryContainer,
                                                            ),
                                                      ),
                                                  ],
                                                ),
                                              ),
                                            ],
                                          );
                                        },
                                      ),
                                    ),
                                  ),
                                  if (song != null)
                                    Row(
                                      spacing: 5,
                                      children: [
                                        Expanded(
                                          child: Padding(
                                            padding: const EdgeInsets.only(
                                              right: 10,
                                            ),
                                            child: SizedBox(
                                              height: 40,
                                              child: LiveSpectrum(
                                                key: ValueKey(song.id),
                                                radio: true,
                                                active: playing,
                                              ),
                                            ),
                                          ),
                                        ),
                                        if (!guest)
                                          _TunerButton(
                                            radio,
                                            disabled: disabled,
                                          ),
                                        Heart(song, radio: true),
                                        ActionButton(
                                          radio: true,
                                          tooltip: '丢弃 FM 曲目',
                                          icon: const Icon(
                                            Icons.delete_outline_rounded,
                                          ),
                                          onPressed: disabled
                                              ? null
                                              : () => advance(discard: true),
                                        ),
                                        ActionButton(
                                          radio: true,
                                          tooltip: '下一首 FM',
                                          icon: const Icon(
                                            Icons.skip_next_rounded,
                                          ),
                                          onPressed: disabled ? null : advance,
                                        ),
                                      ],
                                    )
                                  else
                                    const SizedBox(height: 48),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                    );
                  },
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}

class _TunerButton extends StatelessWidget {
  const _TunerButton(this.radio, {required this.disabled});
  final PersonalRadio radio;
  final bool disabled;

  @override
  Widget build(BuildContext context) => ActionButton(
    tooltip: '调频',
    radio: true,
    icon: const Icon(Icons.more_horiz_rounded),
    onPressed: disabled
        ? null
        : () => showSongPopup(
            context,
            width: 166,
            child: RadioStations(radio, context),
          ),
  );
}
