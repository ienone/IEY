#import <AppKit/AppKit.h>
#import <MediaPlayer/MediaPlayer.h>

typedef void (*Transport)(int, double);
static NSMutableArray<NSArray *> *registrations;
static NSURLSessionDataTask *download;
static NSString *artworkURL;

static void detach(void) {
    for (NSArray *entry in registrations) {
        MPRemoteCommand *command = entry[0];
        [command removeTarget:entry[1]];
        command.enabled = NO;
    }
    registrations = nil;
}

void iey_mp_listen(Transport handle) {
    dispatch_async(dispatch_get_main_queue(), ^{
        detach();
        registrations = [NSMutableArray new];
        MPRemoteCommandCenter *center = MPRemoteCommandCenter.sharedCommandCenter;
        NSArray *commands = @[center.playCommand, center.pauseCommand, center.togglePlayPauseCommand,
                              center.previousTrackCommand, center.nextTrackCommand, center.changePlaybackPositionCommand];
        [commands enumerateObjectsUsingBlock:^(MPRemoteCommand *cmd, NSUInteger index, BOOL * __unused stop) {
            cmd.enabled = YES;
            id token = [cmd addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent *event) {
                double at = [event isKindOfClass:MPChangePlaybackPositionCommandEvent.class]
                    ? ((MPChangePlaybackPositionCommandEvent *)event).positionTime : 0;
                handle((int)index, at);
                return MPRemoteCommandHandlerStatusSuccess;
            }];
            [registrations addObject:@[cmd, token]];
        }];
    });
}

static NSString *string(const char *value) {
    return value ? ([NSString stringWithUTF8String:value] ?: @"") : @"";
}

void iey_mp_update(const char *title, const char *artist, const char *album, const char *cover,
                   double duration, double position, bool playing) {
    NSString *name = string(title), *performer = string(artist), *collection = string(album), *url = string(cover);
    dispatch_async(dispatch_get_main_queue(), ^{
        MPNowPlayingInfoCenter *center = MPNowPlayingInfoCenter.defaultCenter;
        NSMutableDictionary *info = [@{MPMediaItemPropertyTitle:name, MPMediaItemPropertyArtist:performer,
            MPMediaItemPropertyAlbumTitle:collection, MPMediaItemPropertyPlaybackDuration:@(duration),
            MPNowPlayingInfoPropertyElapsedPlaybackTime:@(position), MPNowPlayingInfoPropertyPlaybackRate:@(playing ? 1.0 : 0.0),
            MPNowPlayingInfoPropertyMediaType:@(MPNowPlayingInfoMediaTypeAudio)} mutableCopy];
        if ([url isEqualToString:artworkURL]) {
            id art = center.nowPlayingInfo[MPMediaItemPropertyArtwork];
            if (art) info[MPMediaItemPropertyArtwork] = art;
        } else {
            [download cancel];
            download = nil;
            artworkURL = url;
            NSURL *source = [NSURL URLWithString:url];
            if ([source.scheme.lowercaseString isEqualToString:@"https"]) {
                download = [NSURLSession.sharedSession dataTaskWithURL:source completionHandler:^(NSData *data, NSURLResponse * __unused response, NSError *err) {
                    if (err || !data.length || data.length > 8 * 1024 * 1024) return;
                    NSImage *image = [[NSImage alloc] initWithData:data];
                    if (!image || image.size.width <= 0) return;
                    dispatch_async(dispatch_get_main_queue(), ^{
                        if (![artworkURL isEqualToString:url] || !center.nowPlayingInfo) return;
                        NSMutableDictionary *withArt = [center.nowPlayingInfo mutableCopy];
                        withArt[MPMediaItemPropertyArtwork] = [[MPMediaItemArtwork alloc] initWithBoundsSize:image.size
                            requestHandler:^NSImage *(CGSize __unused size) { return image; }];
                        center.nowPlayingInfo = withArt;
                    });
                }];
                [download resume];
            }
        }
        center.nowPlayingInfo = info;
        center.playbackState = playing ? MPNowPlayingPlaybackStatePlaying : MPNowPlayingPlaybackStatePaused;
    });
}

void iey_mp_clear(void) {
    dispatch_block_t remove = ^{
        detach();
        [download cancel]; download = nil; artworkURL = nil;
        MPNowPlayingInfoCenter *center = MPNowPlayingInfoCenter.defaultCenter;
        center.playbackState = MPNowPlayingPlaybackStateStopped;
        center.nowPlayingInfo = nil;
    };
    if (NSThread.isMainThread) remove();
    else dispatch_sync(dispatch_get_main_queue(), remove);
}

void iey_toggle_key_window_fullscreen(void) {
    dispatch_async(dispatch_get_main_queue(), ^{
        [NSApp.keyWindow toggleFullScreen:nil];
    });
}
