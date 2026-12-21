//! Exercised without Java, Compose, a network connection, or an audio device.
use iey_core::{
    intent::Command,
    library::LocalSong,
    playback::{PlaybackMode, TrackEnd, TransportAction},
    queue::{restore_queue, resume_point},
    storage::{Cursor, Journal, Store},
    sync::{remote_position, MultiSample, RoomSync},
    timeline::{Entry, Timeline},
    transport::Transport,
};
use std::{fs, path::PathBuf};

struct Temp(PathBuf);
impl Temp {
    fn new() -> Self {
        let dir = std::env::temp_dir().join(format!("iey-session-{:x}", fastrand::u128(..)));
        fs::create_dir(&dir).unwrap();
        Self(dir)
    }
}
impl Drop for Temp {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}
fn track(id: u64) -> LocalSong {
    LocalSong {
        id,
        name: format!("曲目 {id}"),
        artists: vec!["甲".into()],
        album: "测试".into(),
        duration_ms: 20_000,
        cover_url: None,
        artist_refs: vec![],
        album_id: None,
    }
}
#[test]
fn resume_edit_play_sync_checkpoint_and_reopen() {
    let dir = Temp::new();
    let mut disk = Store::new(dir.0.clone());
    let legacy = serde_json::json!({
        "revision":"kotlin-1",
        "queue":{"tracks":[track(7),track(8),track(7)],"originalIds":[7,7,8],
            "fetched":3,"source":"playlist/123","playlistOrder":[7,7,8,9,11]},
        "initial":{"songId":7,"positionMs":450,"queueIndex":2}
    });
    fs::write(dir.0.join("1.queue"), legacy.to_string()).unwrap();
    fs::write(
        dir.0.join("1.position"),
        r#"{"revision":"wrong","head":{"songId":8,"positionMs":765}}"#,
    )
    .unwrap();
    let snapshot = disk.load("1").unwrap().unwrap();
    let mut queue = snapshot.queue;
    let head = snapshot.head;
    let plan = restore_queue(
        queue.tracks.iter().map(|t| t.id).collect(),
        head.song_id,
        head.queue_index,
        false,
        queue.original_slots.take(),
        queue.original_ids.take(),
    )
    .unwrap();
    assert_eq!(plan.slot, 2);
    let point = resume_point(
        head.position_ms,
        queue.tracks[plan.slot as usize].duration_ms,
    );
    let mut transport = Transport::default();
    let start = transport.send(Command::Seek, head.song_id, Some(point.position), false);
    assert_eq!(start.intent.unwrap().seek_ms, Some(450));
    assert!(!start.intent.unwrap().playing);

    let mut list = Timeline::default();
    let rows = queue
        .tracks
        .iter()
        .enumerate()
        .map(|(key, t)| Entry {
            key: key as i64,
            song: t.id,
        })
        .collect();
    list.replace(
        rows,
        plan.slot,
        PlaybackMode::Shuffle,
        false,
        plan.originals,
        vec![],
    );
    assert_eq!(list.change_mode(PlaybackMode::ListLoop).slot, 1);
    list.enqueue(Entry { key: 3, song: 9 }, true, None).unwrap();
    let order = list.append(vec![Entry { key: 4, song: 9 }, Entry { key: 5, song: 11 }]);
    assert_eq!(order.keys, [0, 2, 3, 1, 5]);
    let removed = list.pending_entry(1).unwrap();
    list.remove(1).unwrap();
    list.undo(removed.key).unwrap();
    list.move_pending(1, 2).unwrap();

    let current = list.current().unwrap();
    let playing = transport.send(Command::Toggle, current.song, None, false);
    assert!(playing.intent.unwrap().playing);
    let mut history = Journal::default();
    history.record(queue.tracks[current.key as usize].clone(), 100, false);
    history.credit(7, 5);
    let complete = TrackEnd {
        song: current.song,
        owner: Some(1),
        seconds: 5,
        sync: true,
        trial: false,
        timer_song: None,
        remaining_ns: None,
        room: false,
        radio: false,
        mode: list.mode(),
        source: queue.source.clone(),
        has_next: list.has_next(),
    }
    .complete();
    assert_eq!(complete.action, TransportAction::Next);
    assert_eq!(complete.report.unwrap().source, Some(123));
    let slot = list.step(1);
    let song = list.current().unwrap().song;
    transport.send(Command::Play, song, None, false);
    assert!(!transport.accepts(playing.selection));
    assert_eq!(song, 9);
    let mut room = RoomSync::default();
    room.attach(Some(1), Some("room".into()));
    let input = room.ticket();
    let poll = room.poll(input, vec![9, 11], 2, 10_000).unwrap();
    assert!(poll.play && poll.changed);
    let seek = remote_position(10_000, 1700, 10_350, true, 20_000);
    let follow = transport.send(Command::FollowRoom, song, Some(seek), true);
    assert!(follow.advance_clock);
    assert_eq!(follow.intent.unwrap().seek_ms, Some(2050));
    room.acknowledge(input, 10_000);
    assert!(!room.poll(input, vec![], 2, 10_000).unwrap().play);
    queue.tracks.extend([track(9), track(9), track(11)]);
    queue.tracks = list
        .order()
        .keys
        .iter()
        .map(|&k| queue.tracks[k as usize].clone())
        .collect();
    queue.manual_ids = vec![9];
    queue.fetched = 5;
    queue.playlist_order = Some(vec![]);
    let cursor = |position_ms| Cursor {
        song_id: song,
        queue_index: slot,
        position_ms,
    };
    disk.save("1", Some(queue.clone()), cursor(seek)).unwrap();
    assert!(transport.accepts(follow.selection));
    disk.save("1", None, cursor(4800)).unwrap();
    disk.save_history("1", history).unwrap();
    drop(disk);
    let mut disk = Store::new(dir.0.clone());
    let reopened = disk.load("1").unwrap().unwrap();
    assert_eq!(reopened.head, cursor(4800));
    assert_eq!(reopened.queue, queue);
    assert_eq!(
        reopened.queue.tracks[reopened.head.queue_index as usize].id,
        9
    );
    assert_eq!(
        disk.history("1").unwrap().stats(7).unwrap().heard_seconds,
        5
    );
    assert!(disk.load("2").unwrap().is_none());
    assert!(disk.history("2").unwrap().plays.is_empty());
    assert!(disk.clear("../another").is_err());
}
#[test]
fn multiplayer_rejects_stale_heartbeats_and_only_skips_one_preview() {
    let mut room = RoomSync::default();
    room.attach(Some(8), Some("test".into()));
    let beat = |v: &str, id: &str| MultiSample {
        entry: Some(id.into()),
        version: Some(v.into()),
        time: 500,
        elapsed: 100,
        duration: Some(4100),
        position: 0,
        preview_with_others: false,
        playing: true,
        different_song: false,
        force: false,
    };
    assert!(room.sample(beat("2", "a")).unwrap().align);
    assert!(room.sample(beat("1", "b")).is_none());
    room.ended("a".into(), true);
    let same = room.sample(beat("3", "a")).unwrap();
    assert!(!same.align && same.check_preview);
    assert!(room.confirm_preview("a".into()));
    assert!(!room.confirm_preview("a".into()));
    room.pause(true);
    assert!(!room.sample(beat("4", "b")).unwrap().align);
    room.pause(false);
    assert!(room.sample(beat("4", "b")).unwrap().align);
}

#[test]
fn replaying_another_occurrence_rejects_stale_decoder_callbacks() {
    let mut transport = Transport::default();
    let start = transport.send(Command::Play, 3, None, false);
    let fresh = transport.send(Command::Play, 3, None, false);
    assert!(fresh.selection > start.selection);
    assert!(!transport.accepts(start.selection));
    assert!(transport.switch_stream(start.selection, 0, 3000).is_none());
    assert!(transport.accepts(fresh.selection));
    assert!(transport.stop().intent.is_none());
    assert!(!transport.accepts(fresh.selection));
}

#[test]
fn a_late_cursor_cannot_move_a_different_queue_or_resurrect_a_clear() {
    let dir = Temp::new();
    let mut disk = Store::new(dir.0.clone());
    let first = disk.replace_queue("guest", vec![1, 1], 450).unwrap();
    disk.save_cursor("guest", &first, 123).unwrap();
    let load = |owner| disk.load_snapshot::<Vec<u64>, u64>(owner).unwrap().unwrap();
    assert_eq!(load("guest").head, 123);
    let second = disk.replace_queue("guest", vec![7], 200).unwrap();
    assert_ne!(first, second);
    disk.save_cursor("guest", &first, 987).unwrap();
    let restored = load("guest");
    assert_eq!(restored.head, 200);
    assert_eq!(restored.queue, [7]);
    disk.save_cursor("guest", &second, 350).unwrap();
    disk.save_cursor("guest", &first, 988).unwrap();
    assert_eq!(load("guest").head, 350);
    disk.clear("guest").unwrap();
    assert!(disk.save_cursor("guest", &second, 444).is_err());
    assert!(disk
        .load_snapshot::<Vec<u64>, u64>("guest")
        .unwrap()
        .is_none());
}
