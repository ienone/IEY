#import <AppKit/AppKit.h>
#import <ImageIO/ImageIO.h>
#import <MediaPlayer/MediaPlayer.h>
#import <QuartzCore/CAMetalLayer.h>
#import <QuartzCore/CATransaction.h>
#import <malloc/malloc.h>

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

// The CDN may return an original even when the media session requests 400 px.
// Decode at the target size so the system artwork callback never retains the original.
static NSImage *mediaArtwork(NSData *data) {
    CGImageSourceRef source = CGImageSourceCreateWithData((__bridge CFDataRef)data, NULL);
    if (!source) return nil;
    NSDictionary *options = @{
        (__bridge NSString *)kCGImageSourceCreateThumbnailFromImageAlways: @YES,
        (__bridge NSString *)kCGImageSourceCreateThumbnailWithTransform: @YES,
        (__bridge NSString *)kCGImageSourceThumbnailMaxPixelSize: @400,
        (__bridge NSString *)kCGImageSourceShouldCacheImmediately: @YES
    };
    CGImageRef thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, (__bridge CFDictionaryRef)options);
    CFRelease(source);
    if (!thumbnail) return nil;
    NSImage *image = [[NSImage alloc] initWithCGImage:thumbnail size:NSZeroSize];
    CGImageRelease(thumbnail);
    return image;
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
                    NSImage *image = mediaArtwork(data);
                    if (!image) return;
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

// AWT and Skiko each keep a drawable pool after a window is hidden. Retire
// the full-size surfaces before the window leaves NSApp.windows. Never resize
// the window itself: Compose keeps its bounds for the next open.
static void releaseDrawables(CALayer *layer) {
    if ([layer isKindOfClass:CAMetalLayer.class]) {
        ((CAMetalLayer *)layer).drawableSize = CGSizeMake(1, 1);
    }
    for (CALayer *child in layer.sublayers) releaseDrawables(child);
}

void iey_configure_window_buffers(uintptr_t handle, int release) {
    dispatch_async(dispatch_get_main_queue(), ^{
        // A queued callback can outlive its window. Never dereference the handle.
        for (NSWindow *window in NSApp.windows) {
            if ((uintptr_t)(__bridge void *)window != handle) continue;
            CALayer *root = window.contentView.layer;
            if (release) {
                if (!window.visible) releaseDrawables(root);
                return;
            }
            if (![root isKindOfClass:CAMetalLayer.class]) return;
            // Skiko already double-buffers its own layer. AWT defaults to three.
            ((CAMetalLayer *)root).maximumDrawableCount = 2;
            return;
        }
    });
}

void iey_flush_layer_transaction(void) {
    // Transactions are thread-local. The AWT event thread can keep the detached
    // layers alive indefinitely while playback continues without a window.
    [CATransaction flush];
}

// Skiko draws into its own child layer. Once resizing has finished, the
// opaque host only needs its presented drawable. Changing the pool size
// invalidates unused drawables without changing the view's size or scale.
void iey_trim_host_drawables(uintptr_t handle) {
    dispatch_async(dispatch_get_main_queue(), ^{
        for (NSWindow *window in NSApp.windows) {
            if ((uintptr_t)(__bridge void *)window != handle) continue;
            if (!window.visible || window.miniaturized || window.inLiveResize) return;
            CALayer *root = window.contentView.layer;
            if (![root isKindOfClass:CAMetalLayer.class]) return;
            for (CALayer *child in root.sublayers) {
                if (![child isKindOfClass:CAMetalLayer.class] || child.hidden ||
                    !CGRectContainsRect(child.frame, root.bounds)) continue;
                CAMetalLayer *host = (CAMetalLayer *)root;
                CGSize size = host.drawableSize;
                if (size.width <= 1 || size.height <= 1) return;
                // Never shrink a visible AWT blit destination. Restore its
                // exact dimensions before committing the transaction.
                [CATransaction begin];
                [CATransaction setDisableActions:YES];
                host.drawableSize = CGSizeMake(size.width + 1, size.height);
                host.drawableSize = size;
                [CATransaction commit];
                return;
            }
        }
    });
}

void iey_trim_free_pages(void) {
    malloc_zone_pressure_relief(NULL, 0);
}
