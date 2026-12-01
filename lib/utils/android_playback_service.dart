import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import '../models/app.dart';

typedef _Playback = ({
  String id,
  String title,
  bool playing,
  int durationMs,
  double speed,
  bool? leader,
});

class AndroidPlaybackService {
  static const _channel = MethodChannel('synctube/playback');
  static AppModel? _room;
  static _Playback? _published;
  static int _positionMs = 0;
  static final _elapsed = Stopwatch();

  static void attach(AppModel room) {
    if (!Platform.isAndroid) return;
    final previous = _room;
    if (previous != null) detach(previous);
    _room = room;
    room.addListener(_refresh);
    room.player.addListener(_refresh);
    room.playlist.addListener(_refresh);
    room.chatPanel.addListener(_refresh);
    _channel.setMethodCallHandler((call) async {
      if (_published == null || _room != room) return;
      switch (call.method) {
        case 'setPlaying':
          room.player.userSetPlayerState(call.arguments as bool);
        case 'seekTo':
          if ((_published?.durationMs ?? 0) > 0) {
            await room.player.seekTo(
              Duration(milliseconds: call.arguments as int),
            );
            if (_room == room) _refresh(forcePosition: true);
          }
        case 'setLeader':
          if (room.chatPanel.isConnected && room.isLeader() != call.arguments) {
            room.requestLeader();
          }
      }
    });
    _refresh();
  }

  static void detach(AppModel room) {
    if (_room != room) return;
    room.removeListener(_refresh);
    room.player.removeListener(_refresh);
    room.playlist.removeListener(_refresh);
    room.chatPanel.removeListener(_refresh);
    _room = null;
    _channel.setMethodCallHandler(null);
    _refresh();
  }

  static void _refresh({bool forcePosition = false}) async {
    final room = _room;
    final item = room?.playlist.getItem(room.playlist.pos);
    final value = room?.player.controller?.value;
    _Playback? playback;
    var positionMs = 0;
    if (room != null &&
        room.hasBackgroundAudio &&
        item != null &&
        item.isPlayable() &&
        !room.player.isIframe()) {
      positionMs = value?.position.inMilliseconds ?? 0;
      final playing = value?.isPlaying ?? false;
      playback = (
        id: item.url,
        title: item.title,
        playing: playing,
        durationMs: value?.duration.inMilliseconds ?? 0,
        speed: playing && value != null && !value.isBuffering
            ? value.playbackSpeed
            : 0.0,
        leader: room.chatPanel.isConnected ? room.isLeader() : null,
      );
    }
    if (playback == _published) {
      if (playback == null) return;
      // Android advances the seekbar from the last reported position and speed.
      final expected =
          _positionMs + _elapsed.elapsedMilliseconds * playback.speed;
      final tolerance = playback.speed == 0 ? 1 : 750;
      if (!forcePosition && (positionMs - expected).abs() < tolerance) return;
    }
    _published = playback;
    _positionMs = positionMs;
    _elapsed
      ..reset()
      ..start();
    try {
      await _channel.invokeMethod<void>('updatePlayback', {
        'title': playback?.title,
        'playing': playback?.playing ?? false,
        'duration': playback?.durationMs,
        'position': positionMs,
        'speed': playback?.speed,
        'leader': playback?.leader,
      });
    } on PlatformException catch (error) {
      debugPrint('Could not update Android playback service: $error');
    }
  }
}
