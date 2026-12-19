use iey_core::{Availability, IeyCore, IeyError, Quality};

fn cover_url(raw: Option<&str>) -> url::Url {
    let url = url::Url::parse(raw.expect("cover URL")).expect("valid cover URL");
    assert!(url.has_host() && matches!(url.scheme(), "http" | "https"));
    url
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn anonymous_toplists() -> Result<(), IeyError> {
    let charts = IeyCore::new().toplists().await?;
    println!("排行榜 {} 张", charts.len());
    for id in [19723756, 3779629, 2884035, 3778678] {
        let chart = charts.iter().find(|c| c.id == id).expect("official chart");
        assert!(!chart.name.is_empty() && chart.track_count > 0);
        println!(
            "{} {} 首，封面 {}",
            chart.name,
            chart.track_count,
            cover_url(chart.cover_url.as_deref())
        );
    }
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn anonymous_album_detail() -> Result<(), IeyError> {
    let album = IeyCore::new().album_detail(6451).await?;
    assert_eq!(album.id, 6451);
    assert!(!album.name.is_empty() && album.artists.iter().any(|name| name == "陈奕迅"));
    let first = album.tracks.first().expect("album track");
    assert!(first.id > 0 && !first.name.is_empty() && first.duration_ms > 0);
    println!(
        "专辑《{}》{} 首，首曲《{}》，封面 {}",
        album.name,
        album.tracks.len(),
        first.name,
        cover_url(album.cover_url.as_deref())
    );
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn anonymous_artist_song_pages() -> Result<(), IeyError> {
    let core = IeyCore::new();
    let first = core.artist_songs(2116, 0, 5).await?;
    let next = core.artist_songs(2116, 5, 5).await?;
    assert_eq!((first.len(), next.len()), (5, 5));
    assert_ne!(first[0].id, next[0].id);
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn anonymous_artist_top_songs() -> Result<(), IeyError> {
    let artist = IeyCore::new().artist_top_songs(2116).await?;
    assert_eq!((artist.id, artist.name.as_str()), (2116, "陈奕迅"));
    let first = artist.tracks.first().expect("artist top song");
    assert!(first.id > 0 && !first.name.is_empty() && first.duration_ms > 0);
    println!(
        "{}热门歌曲 {} 首，首曲《{}》，封面 {}",
        artist.name,
        artist.tracks.len(),
        first.name,
        cover_url(artist.cover_url.as_deref())
    );
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn search_opens_real_artist_and_album_catalogs() -> Result<(), IeyError> {
    let core = IeyCore::new();
    let artist = core
        .search_artists("陈奕迅", 0, 5)
        .await?
        .into_iter()
        .find(|entry| entry.id == 2116)
        .expect("陈奕迅 search result");
    cover_url(artist.cover_url.as_deref());
    let profile = core.artist_top_songs(artist.id).await?;
    assert!(profile.tracks.iter().any(|track| track
        .artist_refs
        .iter()
        .any(|credit| credit.id == artist.id)));
    let releases = core.artist_albums(artist.id, 0, 3).await?;
    assert!(!releases.is_empty());
    let album = core
        .search_albums("U87", 0, 5)
        .await?
        .into_iter()
        .find(|entry| entry.artists.iter().any(|name| name == "陈奕迅"))
        .expect("U87 album result");
    let detail = core.album_detail(album.id).await?;
    assert_eq!(album.name, detail.name);
    assert!(detail
        .tracks
        .iter()
        .any(|track| track.album_id == Some(album.id)));
    println!(
        "{} · {} 首热门歌曲，{} 张返回专辑；《{}》{} 首",
        artist.name,
        profile.tracks.len(),
        releases.len(),
        album.name,
        detail.tracks.len()
    );
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn anonymous_search_lyrics_stream() -> Result<(), IeyError> {
    let core = IeyCore::new();
    let playlists = core.personalized_playlists(3).await?;
    let first = playlists.first().expect("recommended playlist");
    let cover = cover_url(first.cover_url.as_deref());
    println!(
        "推荐歌单 {} 张：{}，封面 {}",
        playlists.len(),
        first.name,
        cover
    );
    let songs = core.personalized_new_songs(3).await?;
    println!(
        "推荐新歌 {} 首：{}",
        songs.len(),
        songs.first().expect("recommended song").name
    );
    let tracks = core.search_tracks("海阔天空", 0, 1).await?;
    assert!(!tracks.is_empty());
    println!("搜索命中 {} 首，首条为 {}", tracks.len(), tracks[0].name);
    let lyrics = core.lyrics(418603077).await?;
    let words: usize = lyrics.lines.iter().map(|line| line.words.len()).sum();
    assert!(words > 0, "no timed words");
    println!(
        "418603077 歌词 {} 行，{} 个逐字时间片",
        lyrics.lines.len(),
        words
    );
    let stream = core.resolve_stream(347230, Quality::Standard).await?;
    assert_eq!(stream.song_id, 347230);
    assert!(matches!(
        stream.availability,
        Availability::Playable | Availability::TrialOnly
    ));
    let url = url::Url::parse(stream.url.as_deref().expect("playable URL")).unwrap();
    assert!(matches!(url.scheme(), "http" | "https"));
    println!("播放地址主机 {}", url.host_str().unwrap());
    println!(
        "347230 音源 {:?}，实际音质 {:?}",
        stream.availability, stream.actual_quality
    );
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn song_comments_browse_hot_and_latest_pages() -> Result<(), IeyError> {
    let core = IeyCore::new();
    for latest in [false, true] {
        let first = core.song_comments(347230, latest, 1, "0").await?;
        assert!(first.total_count > 20 && first.has_more);
        assert!(first
            .comments
            .iter()
            .all(|row| !row.content.is_empty() && !row.author.is_empty()));
        let next = core
            .song_comments(347230, latest, 2, first.cursor.as_deref().unwrap_or("0"))
            .await?;
        assert!(next
            .comments
            .iter()
            .any(|row| first.comments.iter().all(|previous| previous.id != row.id)));
    }
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn comment_thread_follows_server_time_to_distinct_replies() -> Result<(), IeyError> {
    let core = IeyCore::new();
    let song = 347230;
    let hot = core.song_comments(song, false, 1, "0").await?;
    let parent = hot
        .comments
        .iter()
        .find(|row| row.reply_count > 20)
        .expect("active discussion");
    let first = core.comment_replies(song, parent.id, None).await?;
    assert!(first.has_more && first.total_count >= 20);
    let cursor = first.cursor.as_deref().unwrap().parse::<i64>().unwrap();
    let next = core.comment_replies(song, parent.id, Some(cursor)).await?;
    assert!(next
        .comments
        .iter()
        .any(|reply| first.comments.iter().all(|seen| seen.id != reply.id)));
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn related_tracks_return_catalog_entries() -> Result<(), IeyError> {
    let core = IeyCore::new();
    assert_eq!(core.track_detail(347230).await?.id, 347230);
    let tracks = core.similar_tracks(347230).await?;
    assert!(!tracks.is_empty());
    assert!(tracks
        .iter()
        .all(|s| s.id > 0 && s.id != 347230 && !s.name.is_empty()));
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn search_terms_cover_trending_and_suggestions() -> Result<(), IeyError> {
    let core = IeyCore::new();
    for query in ["", "陈奕"] {
        let terms = core.search_terms(query.into()).await?;
        assert!(!terms.is_empty(), "empty terms for {query}");
    }
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn lyric_search_returns_playable_metadata() -> Result<(), IeyError> {
    let songs = IeyCore::new().lyric_search("故事的小黄花", 0, 10).await?;
    assert!(songs
        .iter()
        .any(|song| song.name.contains("晴天") && song.id > 0));
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn player_song_counts() -> Result<(), IeyError> {
    let core = IeyCore::new();
    assert!(core.song_hearts(347230).await? > 0);
    assert!(core.song_comment_count(347230).await? > 0);
    Ok(())
}

#[tokio::test]
#[ignore = "contacts the live NetEase API anonymously"]
async fn song_details_have_metadata_and_encyclopedia() -> Result<(), IeyError> {
    let core = IeyCore::new();
    for section in ["metadata", "credits", "playlists"] {
        let raw = core.song_context(347230, section.into()).await?;
        let json: serde_json::Value = serde_json::from_str(&raw).unwrap();
        match section {
            "metadata" => assert_eq!(json["songs"][0]["id"], 347230),
            "playlists" => assert!(!json["playlists"].as_array().unwrap().is_empty()),
            _ => assert!(json["data"]["blocks"]
                .as_array()
                .unwrap()
                .iter()
                .any(|block| block["bizCode"] == "songDetailNewSongWiki")),
        }
    }
    Ok(())
}
