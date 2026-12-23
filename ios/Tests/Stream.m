#import <Foundation/Foundation.h>
#import <mpv/stream_cb.h>
extern int MZOpenStream(void *, char *, mpv_stream_cb_info *);

int main(int argc, char **argv) {
    @autoreleasepool {
        NSMutableURLRequest *request = [NSMutableURLRequest requestWithURL:[NSURL URLWithString:@(argv[1])]];
        [request setValue:@"fixture" forHTTPHeaderField:@"X-Plex-Token"];
        mpv_stream_cb_info info = {0};
        assert(MZOpenStream((__bridge void *)request, NULL, &info) == 0);
        void *stream = info.cookie;
        assert(info.size_fn(stream) == 3000000);
        char bytes[100];
        assert(info.read_fn(stream, bytes, 100) == 100 && bytes[0] == 1);
        assert(info.seek_fn(stream, 2999990) == 2999990);
        assert(info.read_fn(stream, bytes, 100) == 10 && bytes[9] == 2);
        assert(info.read_fn(stream, bytes, 100) == 0);
        assert(info.seek_fn(stream, 20) == 20);
        assert(info.read_fn(stream, bytes, 100) == 100 && bytes[0] == 1);
        info.cancel_fn(stream);
        assert(info.read_fn(stream, bytes, 100) == -1);
        info.close_fn(stream);
        request.URL = [request.URL URLByAppendingPathComponent:@"redirect"];
        assert(MZOpenStream((__bridge void *)request, NULL, &info) < 0);
    }
}
