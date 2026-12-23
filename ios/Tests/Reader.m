#import "MizuneMedia.h"
int main(int argc, const char **argv) {
    @autoreleasepool {
        if (argc != 3) return 1;
        for (int i = 1; i < argc; ++i) {
            NSArray *tracks = [[MZSubtitles new] scan:[NSString stringWithUTF8String:argv[i]]];
            if (tracks.count != 1) return 2;
            NSDictionary *packet = [tracks.firstObject[@"packets"] firstObject];
            if (![packet[@"text"] containsString:@"食べた"] || fabs([packet[@"start"] doubleValue] - 1) > .1 ||
                fabs([packet[@"end"] doubleValue] - 2) > .1) return 3;
        }
    }
    return 0;
}
