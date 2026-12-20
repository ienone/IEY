import 'dart:async';
import 'dart:io' show pid;

import 'package:dbus/dbus.dart';

import 'controls.dart';

/// Export a player only while IEY has a current track and the user allows it.
/// The session bus connection is private to this endpoint. Closing it removes
/// the name and the object together, including during a rapid off/on toggle.
class MprisControls implements MediaControls {
  static const name = 'org.mpris.MediaPlayer2.iey';
  MediaHandler? _handler;
  DBusClient? _bus;
  MprisPlayer? _player;
  Future<void> _pending = Future.value();

  @override
  void listen(MediaHandler? handler) => _handler = handler;

  @override
  Future<void> update(MediaState? state) {
    final result = _pending.then((_) => _publish(state));
    _pending = result.onError((Object _, _) {});
    return result;
  }

  Future<void> _publish(MediaState? state) async {
    if (state == null) {
      _player = null;
      final bus = _bus;
      _bus = null;
      await bus?.close();
      return;
    }
    if (_player case final player?) return player.update(state);
    final bus = DBusClient.session();
    try {
      final player = MprisPlayer(state, (action, [value]) async {
        await _handler?.call(action, value);
      });
      await bus.registerObject(player);
      // Another running copy can own the base name. Keep a stable MPRIS
      // instance instead of reconnecting on every player notification.
      Future<bool> claim(String id) async =>
          await bus.requestName(id, flags: {DBusRequestNameFlag.doNotQueue}) ==
          DBusRequestNameReply.primaryOwner;
      if (!await claim(name) && !await claim('$name.instance$pid')) {
        await bus.close();
        return;
      }
      _bus = bus;
      _player = player;
    } catch (_) {
      await bus.close();
      rethrow;
    }
  }
}

class MprisPlayer extends DBusObject {
  MprisPlayer(this._state, this._send)
    : super(DBusObjectPath('/org/mpris/MediaPlayer2')) {
    if (_state.playing) _elapsed.start();
  }

  static const root = 'org.mpris.MediaPlayer2';
  static const player = '$root.Player';
  final MediaHandler _send;
  MediaState _state;
  final _elapsed = Stopwatch();

  static const _buttons = {
    'Next': MediaAction.next,
    'Previous': MediaAction.previous,
    'Pause': MediaAction.pause,
    'Play': MediaAction.play,
    'PlayPause': MediaAction.toggle,
    'Stop': MediaAction.stop,
  };

  DBusObjectPath get _track =>
      DBusObjectPath('/org/mpris/MediaPlayer2/track/${_state.key}');
  int get _position {
    final now = _state.position * 1000 + _elapsed.elapsedMicroseconds;
    return _state.duration > 0 ? now.clamp(0, _state.duration * 1000) : now;
  }

  DBusDict get _metadata => DBusDict.stringVariant({
    'mpris:trackid': _track,
    if (_state.duration > 0) 'mpris:length': DBusInt64(_state.duration * 1000),
    if (_state.cover case final url?) 'mpris:artUrl': DBusString(url),
    'xesam:title': DBusString(_state.title),
    'xesam:artist': DBusArray.string([_state.artist]),
    'xesam:album': DBusString(_state.album),
  });

  static final _rootProps = <String, DBusValue>{
    'CanQuit': const DBusBoolean(false),
    'CanRaise': const DBusBoolean(false),
    'HasTrackList': const DBusBoolean(false),
    'Identity': const DBusString('IEY'),
    'DesktopEntry': const DBusString('studio.iey.music'),
    'SupportedUriSchemes': DBusArray.string([]),
    'SupportedMimeTypes': DBusArray.string([]),
  };

  Map<String, DBusValue> get _playerProps => {
    'PlaybackStatus': DBusString(_state.playing ? 'Playing' : 'Paused'),
    'Metadata': _metadata,
    'Rate': const DBusDouble(1),
    'MinimumRate': const DBusDouble(1),
    'MaximumRate': const DBusDouble(1),
    'Volume': DBusDouble(_state.volume),
    'Position': DBusInt64(_position),
    'CanGoNext': const DBusBoolean(true),
    'CanGoPrevious': const DBusBoolean(true),
    'CanPlay': const DBusBoolean(true),
    'CanPause': const DBusBoolean(true),
    'CanSeek': DBusBoolean(_state.canSeek),
    'CanControl': const DBusBoolean(true),
  };

  Future<void> update(MediaState state) async {
    final before = _playerProps;
    final previous = _state;
    final drift = (state.position * 1000 - _position).abs();
    _state = state;
    _elapsed
      ..stop()
      ..reset();
    if (state.playing) _elapsed.start();
    final changed = _playerProps
      ..removeWhere(
        (name, value) => name == 'Position' || value == before[name],
      );
    if (changed.isNotEmpty) {
      await emitPropertiesChanged(player, changedProperties: changed);
    }
    // Position advances at Rate between updates. Only jumps need a signal.
    if (state.key == previous.key &&
        (drift > 300000 ||
            (!previous.playing && state.position != previous.position))) {
      await emitSignal(player, 'Seeked', [DBusInt64(state.position * 1000)]);
    }
  }

  @override
  List<DBusIntrospectInterface> introspect() {
    DBusIntrospectMethod method(String name, [List<String> args = const []]) =>
        DBusIntrospectMethod(
          name,
          args: [
            for (final type in args)
              DBusIntrospectArgument(
                DBusSignature(type),
                DBusArgumentDirection.in_,
              ),
          ],
        );
    List<DBusIntrospectProperty> props(Map<String, DBusValue> map) => [
      for (final item in map.entries)
        DBusIntrospectProperty(
          item.key,
          item.value.signature,
          access: {'Rate', 'Volume'}.contains(item.key)
              ? DBusPropertyAccess.readwrite
              : DBusPropertyAccess.read,
        ),
    ];
    return [
      DBusIntrospectInterface(
        root,
        methods: [method('Raise'), method('Quit')],
        properties: props(_rootProps),
      ),
      DBusIntrospectInterface(
        player,
        methods: [
          for (final name in _buttons.keys) method(name),
          method('Seek', ['x']),
          method('SetPosition', ['o', 'x']),
          method('OpenUri', ['s']),
        ],
        signals: [
          DBusIntrospectSignal(
            'Seeked',
            args: [
              DBusIntrospectArgument(
                DBusSignature('x'),
                DBusArgumentDirection.out,
              ),
            ],
          ),
        ],
        properties: props(_playerProps),
      ),
    ];
  }

  Map<String, DBusValue>? _properties(String name) => switch (name) {
    root => _rootProps,
    player => _playerProps,
    _ => null,
  };

  @override
  Future<DBusMethodResponse> getProperty(String interface, String name) async {
    final value = _properties(interface)?[name];
    return value == null
        ? DBusMethodErrorResponse.unknownProperty()
        : DBusGetPropertyResponse(value);
  }

  @override
  Future<DBusMethodResponse> getAllProperties(String interface) async {
    final props = _properties(interface);
    return props == null
        ? DBusMethodErrorResponse.unknownInterface()
        : DBusGetAllPropertiesResponse(props);
  }

  @override
  Future<DBusMethodResponse> setProperty(
    String interface,
    String name,
    DBusValue value,
  ) async {
    if (_properties(interface)?[name] == null) {
      return DBusMethodErrorResponse.unknownProperty();
    }
    if (name != 'Volume' && name != 'Rate') {
      return DBusMethodErrorResponse.propertyReadOnly();
    }
    if (value is! DBusDouble || !value.value.isFinite) {
      return DBusMethodErrorResponse.invalidArgs();
    }
    if (name == 'Volume') {
      await _send(MediaAction.volume, value.value.clamp(0.0, 1.0));
    } else if (value.value == 0) {
      await _send(MediaAction.pause);
    } else if (value.value != 1) {
      return DBusMethodErrorResponse.notSupported();
    }
    return DBusMethodSuccessResponse();
  }

  @override
  Future<DBusMethodResponse> handleMethodCall(DBusMethodCall methodCall) async {
    if (methodCall.interface == root) {
      return DBusMethodErrorResponse.notSupported();
    }
    if (methodCall.interface != player) {
      return DBusMethodErrorResponse.unknownInterface();
    }
    final button = _buttons[methodCall.name];
    if (button != null) {
      if (methodCall.values.isNotEmpty) {
        return DBusMethodErrorResponse.invalidArgs();
      }
      await _send(button);
    } else if (methodCall.name == 'Seek') {
      if (methodCall.values case [DBusInt64(:final value)]) {
        if (_state.canSeek) {
          final target = (_position + value) ~/ 1000;
          if (target > _state.duration) {
            await _send(MediaAction.next);
          } else {
            await _send(MediaAction.seek, target.clamp(0, _state.duration));
          }
        }
      } else {
        return DBusMethodErrorResponse.invalidArgs();
      }
    } else if (methodCall.name == 'SetPosition') {
      if (methodCall.values case [
        final DBusObjectPath track,
        DBusInt64(:final value),
      ]) {
        if (_state.canSeek &&
            track == _track &&
            value >= 0 &&
            value <= _state.duration * 1000) {
          await _send(MediaAction.seek, value ~/ 1000);
        }
      } else {
        return DBusMethodErrorResponse.invalidArgs();
      }
    } else {
      return methodCall.name == 'OpenUri'
          ? DBusMethodErrorResponse.notSupported()
          : DBusMethodErrorResponse.unknownMethod();
    }
    return DBusMethodSuccessResponse();
  }
}
