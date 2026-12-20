//! Exercised without Java, Compose, a network connection, or an audio device.
use iey_core::{
    intent::Command,
    library::LocalSong,
    playback::{PlaybackMode, TrackEnd, TransportAction},
    player::Player,
    storage::{Journal, Store},
    sync::{remote_position, MultiSample, RoomSync},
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
    let mut p = Player::default();
    let start = p
        .load(disk.load("1").unwrap().unwrap(), PlaybackMode::Shuffle)
        .unwrap();
    assert_eq!(p.order().slot, 2);
    assert_eq!(start.intent.unwrap().seek_ms, Some(450));
    assert!(!start.intent.unwrap().playing);
    p.change_mode(PlaybackMode::ListLoop);
    assert_eq!(p.order().slot, 1);
    assert!(p.enqueue(track(9), true));
    assert!(p.append(p.generation(), 3, vec![track(9), track(11)], Some(vec![])));
    assert!(!p.append(p.generation(), 3, vec![track(9)], None));
    assert_eq!(p.order().keys.len(), 5);
    let removed = p.remove(1).unwrap();
    assert!(p.undo(removed));
    assert!(p.move_pending(1, 2));
    let playing = p.command(Command::Toggle, None, false).unwrap();
    assert!(playing.intent.unwrap().playing);
    let mut history = Journal::default();
    history.record(p.current().unwrap().clone(), 100, false);
    history.credit(7, 5);
    let complete = p
        .finish(
            playing.selection,
            TrackEnd {
                song: 7,
                owner: Some(1),
                seconds: 5,
                sync: true,
                trial: false,
                timer_song: None,
                remaining_ns: None,
                room: false,
                radio: false,
                mode: PlaybackMode::InOrder,
                source: None,
                has_next: false,
            },
        )
        .unwrap();
    assert_eq!(complete.action, TransportAction::Next);
    assert_eq!(complete.report.unwrap().source, Some(123));
    assert!(!p.sample(playing.selection, 9900));
    assert_eq!(p.current().unwrap().id, 9);
    let mut room = RoomSync::default();
    room.attach(Some(1), Some("room".into()));
    let input = room.ticket();
    let poll = room.poll(input, vec![9, 11], 2, 10_000).unwrap();
    assert!(poll.play && poll.changed);
    let seek = remote_position(10_000, 1700, 10_350, true, 20_000);
    let follow = p.command(Command::FollowRoom, Some(seek), true).unwrap();
    assert!(follow.advance_clock);
    assert_eq!(follow.intent.unwrap().seek_ms, Some(2050));
    room.acknowledge(input, 10_000);
    assert!(!room.poll(input, vec![], 2, 10_000).unwrap().play);
    let cp = p.checkpoint().unwrap();
    disk.save("1", Some(cp.queue), cp.head).unwrap();
    assert!(p.sample(follow.selection, 4800));
    disk.save("1", None, p.checkpoint().unwrap().head).unwrap();
    disk.save_history("1", history).unwrap();
    drop(disk);
    let mut disk = Store::new(dir.0.clone());
    let mut reopened = Player::default();
    let resume = reopened
        .load(disk.load("1").unwrap().unwrap(), PlaybackMode::InOrder)
        .unwrap();
    assert_eq!(resume.intent.unwrap().seek_ms, Some(4800));
    assert!(!resume.intent.unwrap().playing);
    assert_eq!(reopened.current().unwrap().id, 9);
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
fn new_playlist_rejects_old_pages_and_stale_decoder_callbacks() {
    let mut p = Player::default();
    let start = p
        .start(
            vec![track(3)],
            0,
            Some("playlist/7".into()),
            PlaybackMode::InOrder,
            None,
        )
        .unwrap();
    let generation = p.generation();
    let fresh = p
        .start(
            vec![track(3)],
            0,
            Some("playlist/8".into()),
            PlaybackMode::InOrder,
            None,
        )
        .unwrap();
    assert!(fresh.selection > start.selection);
    assert!(!p.sample(start.selection, 3000));
    assert!(!p.append(generation, 1, vec![track(4)], None));
    assert!(p.append(p.generation(), 1, vec![track(5)], Some(vec![])));
    assert_eq!(p.select(1).unwrap().intent.unwrap().song, 5);
    assert!(p.step(1).is_none());
    assert!(p.stop().intent.is_none());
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
    disk.clear("guest").unwrap();
    assert!(disk.save_cursor("guest", &second, 444).is_err());
    assert!(disk
        .load_snapshot::<Vec<u64>, u64>("guest")
        .unwrap()
        .is_none());
}
