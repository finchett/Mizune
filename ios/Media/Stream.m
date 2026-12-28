#import "MizuneMedia.h"
#if __has_include(<Libmpv/mpv/stream_cb.h>)
#import <Libmpv/mpv/stream_cb.h>
#else
#import <mpv/stream_cb.h>
#endif

// mpv reads on its demux thread. Let URLSession handle trust and keep the
// credential out of mpv, including any URLs referenced by the video itself.
@interface MZStream : NSObject <NSURLSessionDataDelegate>
@property NSURLRequest *request;
@property NSURLSession *session;
@property NSMutableData *buffer;
@property dispatch_semaphore_t ready;
@property int64_t offset, base, length;
@property BOOL complete, cancelled;
@property NSUInteger expected;
@end

static const int64_t blockSize = 2 * 1024 * 1024;

@implementation MZStream
- (void)URLSession:(NSURLSession *)session task:(NSURLSessionTask *)task
 willPerformHTTPRedirection:(NSHTTPURLResponse *)response newRequest:(NSURLRequest *)request
 completionHandler:(void (^)(NSURLRequest *))completionHandler {
    completionHandler(nil);
}

- (void)URLSession:(NSURLSession *)session dataTask:(NSURLSessionDataTask *)task
 didReceiveResponse:(NSURLResponse *)response completionHandler:(void (^)(NSURLSessionResponseDisposition))reply {
    NSHTTPURLResponse *http = (NSHTTPURLResponse *)response;
    NSString *range = [http valueForHTTPHeaderField:@"Content-Range"];
    long long start, end, size;
    if (http.statusCode == 206 && range && sscanf(range.UTF8String, "bytes %lld-%lld/%lld", &start, &end, &size) == 3
        && start == _base && end >= start && end < size && end - start < blockSize
        && (!_length || size == _length)) {
        _length = size;
        _expected = end - start + 1;
        reply(NSURLSessionResponseAllow);
    } else {
        reply(NSURLSessionResponseCancel);
    }
}

- (void)URLSession:(NSURLSession *)session dataTask:(NSURLSessionDataTask *)task didReceiveData:(NSData *)data {
    if (_buffer.length + data.length <= _expected) [_buffer appendData:data];
    else [task cancel];
}

- (void)URLSession:(NSURLSession *)session task:(NSURLSessionTask *)task didCompleteWithError:(NSError *)error {
    _complete = !error && _expected > 0 && _buffer.length == _expected;
    dispatch_semaphore_signal(_ready);
}

- (BOOL)fetch {
    _base = _offset;
    _expected = 0;
    _buffer = [NSMutableData data];
    _ready = dispatch_semaphore_create(0);
    NSMutableURLRequest *request = [_request mutableCopy];
    int64_t end = _base + (_length ? MIN(blockSize, _length - _base) : blockSize) - 1;
    [request setValue:[NSString stringWithFormat:@"bytes=%lld-%lld", _base, end] forHTTPHeaderField:@"Range"];
    [request setValue:@"identity" forHTTPHeaderField:@"Accept-Encoding"];
    @synchronized (self) {
        if (_cancelled) return NO;
        [[_session dataTaskWithRequest:request] resume];
    }
    dispatch_semaphore_wait(_ready, DISPATCH_TIME_FOREVER);
    if (!_complete) _buffer = nil;
    return _complete;
}
@end

static int64_t readStream(void *cookie, char *buf, uint64_t size) {
    @autoreleasepool {
        MZStream *stream = (__bridge MZStream *)cookie;
        if (stream.cancelled) return -1;
        if (stream.offset == stream.length) return 0;
        if (stream.offset < stream.base || stream.offset - stream.base >= stream.buffer.length) {
            if (![stream fetch]) return -1;
        }
        NSUInteger start = stream.offset - stream.base;
        NSUInteger count = MIN(size, stream.buffer.length - start);
        [stream.buffer getBytes:buf range:NSMakeRange(start, count)];
        stream.offset += count;
        return count;
    }
}

static int64_t seekStream(void *cookie, int64_t offset) {
    MZStream *stream = (__bridge MZStream *)cookie;
    if (stream.cancelled || offset < 0 || offset > stream.length) return -1;
    stream.offset = offset;
    return offset;
}

static int64_t sizeStream(void *cookie) { return [(__bridge MZStream *)cookie length]; }
static void cancelStream(void *cookie) {
    MZStream *stream = (__bridge MZStream *)cookie;
    @synchronized (stream) {
        stream.cancelled = YES;
        [stream.session invalidateAndCancel];
    }
}
static void closeStream(void *cookie) {
    MZStream *stream = CFBridgingRelease(cookie);
    [stream.session invalidateAndCancel];
}

int MZOpenStream(void *request, char *uri, mpv_stream_cb_info *info) {
    @autoreleasepool {
        MZStream *stream = [MZStream new];
        stream.request = (__bridge NSURLRequest *)request;
        NSURLSessionConfiguration *config = NSURLSessionConfiguration.ephemeralSessionConfiguration;
        config.timeoutIntervalForRequest = 20;
        stream.session = [NSURLSession sessionWithConfiguration:config delegate:stream delegateQueue:nil];
        if (![stream fetch]) {
            [stream.session invalidateAndCancel];
            return MPV_ERROR_LOADING_FAILED;
        }
        *info = (mpv_stream_cb_info){.cookie = (__bridge_retained void *)stream, .read_fn = readStream,
            .seek_fn = seekStream, .size_fn = sizeStream, .close_fn = closeStream, .cancel_fn = cancelStream};
        return 0;
    }
}
