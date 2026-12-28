#import "MizuneMedia.h"
#if __has_include(<Libmpv/mpv/client.h>)
#import <Libmpv/mpv/client.h>
#import <Libmpv/mpv/stream_cb.h>
#else
#import <mpv/client.h>
#import <mpv/stream_cb.h>
#endif

extern int MZOpenStream(void *, char *, mpv_stream_cb_info *);

@implementation MZPlayer {
    NSURLRequest *_request;
    mpv_handle *_mpv;
    CAMetalLayer *_surface;
}

- (instancetype)initWithLayer:(CAMetalLayer *)layer {
    if (!(self = [super init])) return nil;
    _surface = layer;
    _mpv = mpv_create();
    if (!_mpv) return nil;
    int64_t wid = (int64_t)(__bridge void *)layer;
    if (mpv_set_option(_mpv, "wid", MPV_FORMAT_INT64, &wid) < 0) return nil;
    NSDictionary *options = @{
        @"vo": @"gpu-next", @"gpu-api": @"vulkan", @"gpu-context": @"moltenvk",
        @"hwdec": @"videotoolbox", @"alang": @"ja,jpn", @"sid": @"no",
        @"sub-auto": @"no", @"audio-file-auto": @"no", @"keep-open": @"yes",
        @"pause": @"yes", @"osd-level": @"0", @"load-scripts": @"no",
        @"access-references": @"no"
    };
    for (NSString *name in options) {
        if (mpv_set_option_string(_mpv, name.UTF8String, [options[name] UTF8String]) < 0) return nil;
    }
    if (mpv_initialize(_mpv) < 0) return nil;
    return self;
}

- (BOOL)stream:(NSURLRequest *)request {
    _request = [request copy];
    return _mpv && mpv_stream_cb_add_ro(_mpv, "mizune", (__bridge void *)_request, MZOpenStream) >= 0
        && [self load:@"mizune://video"];
}

- (BOOL)load:(NSString *)path {
    const char *args[] = {"loadfile", path.UTF8String, "replace", NULL};
    return _mpv && mpv_command_async(_mpv, 0, args) >= 0;
}

- (NSString *)read:(NSString *)name {
    if (!_mpv) return nil;
    char *value = mpv_get_property_string(_mpv, name.UTF8String);
    if (!value) return nil;
    NSString *result = [NSString stringWithUTF8String:value];
    mpv_free(value);
    return result;
}

- (BOOL)write:(NSString *)name value:(NSString *)value {
    return _mpv && mpv_set_property_string(_mpv, name.UTF8String, value.UTF8String) >= 0;
}

- (NSString *)playbackError {
    while (_mpv) {
        mpv_event *event = mpv_wait_event(_mpv, 0);
        if (event->event_id == MPV_EVENT_NONE) break;
        int code = event->error;
        if (event->event_id == MPV_EVENT_END_FILE) code = ((mpv_event_end_file *)event->data)->error;
        if (code < 0) return [NSString stringWithUTF8String:mpv_error_string(code)];
    }
    return nil;
}

- (BOOL)screenshot:(NSString *)path {
    const char *args[] = {"screenshot-to-file", path.fileSystemRepresentation, "video", NULL};
    return _mpv && mpv_command(_mpv, args) >= 0;
}

// A second decoder leaves the playback position and selected subtitle untouched.
+ (BOOL)audio:(NSString *)path output:(NSString *)output track:(int)track
        start:(double)start end:(double)end wave:(BOOL)wave {
    mpv_handle *handle = mpv_create();
    if (!handle) return NO;
    NSMutableDictionary *options = [@{
        @"vid": @"no", @"sid": @"no", @"ao": @"pcm", @"ao-pcm-file": output,
        @"ao-pcm-waveheader": wave ? @"yes" : @"no", @"audio-format": @"s16",
        @"audio-samplerate": @"16000", @"audio-channels": @"mono", @"untimed": @"yes",
        @"load-scripts": @"no", @"access-references": @"no", @"idle": @"no",
        @"keep-open": @"no", @"start": @(MAX(0, start)).stringValue, @"end": @(end).stringValue
    } mutableCopy];
    if (track > 0) options[@"aid"] = @(track).stringValue;
    for (NSString *key in options) {
        if (mpv_set_option_string(handle, key.UTF8String, [options[key] UTF8String]) < 0) {
            mpv_terminate_destroy(handle);
            return NO;
        }
    }
    BOOL success = NO;
    const char *args[] = {"loadfile", path.fileSystemRepresentation, NULL};
    if (mpv_initialize(handle) >= 0 && mpv_command(handle, args) >= 0) {
        NSTimeInterval deadline = NSProcessInfo.processInfo.systemUptime + (wave ? 20 : 180);
        while (NSProcessInfo.processInfo.systemUptime < deadline) {
            mpv_event *event = mpv_wait_event(handle, 0.25);
            if (event->event_id == MPV_EVENT_SHUTDOWN) break;
            if (event->event_id == MPV_EVENT_END_FILE) {
                success = ((mpv_event_end_file *)event->data)->error >= 0;
                break;
            }
        }
    }
    mpv_terminate_destroy(handle);
    return success;
}

- (void)close {
    mpv_handle *handle = _mpv;
    _mpv = NULL;
    if (!handle) return;
    // Rendering can be waiting on the main thread. Keep the layer until shutdown completes.
    CAMetalLayer *layer = _surface;
    NSURLRequest *request = _request;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        mpv_terminate_destroy(handle);
        dispatch_async(dispatch_get_main_queue(), ^{ (void)layer; (void)request; });
    });
}

- (void)dealloc { [self close]; }
@end
