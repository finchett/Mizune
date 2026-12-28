#import "MizuneMedia.h"
#import <stdatomic.h>
#if TARGET_OS_IOS
@import Libavformat;
@import Libavcodec;
@import Libavutil;
#else
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#endif

static NSString *tag(AVStream *stream, const char *key) {
    const AVDictionaryEntry *entry = av_dict_get(stream->metadata, key, NULL, 0);
    return entry ? [NSString stringWithUTF8String:entry->value] ?: @"" : @"";
}

static NSString *packetText(AVPacket *packet, enum AVCodecID codec) {
    int size = packet->size;
    uint8_t *bytes = packet->data;
    if (codec == AV_CODEC_ID_MOV_TEXT) {
        if (size < 2) return nil;
        size = MIN((bytes[0] << 8) | bytes[1], size - 2);
        bytes += 2;
    }
    if (size <= 0 || size > 1024 * 1024) return nil;
    return [[NSString alloc] initWithBytes:bytes length:size encoding:NSUTF8StringEncoding];
}

@implementation MZSubtitles {
    atomic_bool _cancelled;
}

- (void)cancel { atomic_store(&_cancelled, true); }

- (NSArray *)scan:(NSString *)path {
    AVFormatContext *input = NULL;
    AVPacket *packet = av_packet_alloc();
    NSMutableDictionary<NSNumber *, NSDictionary *> *tracks = [NSMutableDictionary dictionary];
    AVDictionary *options = NULL;
    av_dict_set(&options, "protocol_whitelist", "file", 0);
    av_dict_set(&options, "format_whitelist", "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2", 0);
    int opened = avformat_open_input(&input, path.fileSystemRepresentation, NULL, &options);
    av_dict_free(&options);
    if (packet && opened >= 0 && avformat_find_stream_info(input, NULL) >= 0) {
        for (unsigned i = 0; i < input->nb_streams; ++i) {
            AVStream *stream = input->streams[i];
            enum AVCodecID codec = stream->codecpar->codec_id;
            if (stream->codecpar->codec_type != AVMEDIA_TYPE_SUBTITLE) continue;
            if (codec == AV_CODEC_ID_HDMV_PGS_SUBTITLE || codec == AV_CODEC_ID_DVB_SUBTITLE ||
                codec == AV_CODEC_ID_DVD_SUBTITLE) {
                tracks[@(i)] = @{@"name": tag(stream, "title"), @"language": tag(stream, "language"),
                                 @"picture": @(i)};
                continue;
            }
            BOOL ass = codec == AV_CODEC_ID_ASS || codec == AV_CODEC_ID_SSA;
            if (!ass && codec != AV_CODEC_ID_SUBRIP && codec != AV_CODEC_ID_TEXT &&
                codec != AV_CODEC_ID_MOV_TEXT && codec != AV_CODEC_ID_WEBVTT) continue;
            NSString *name = tag(stream, "title");
            tracks[@(i)] = @{@"name": name.length ? name : [NSString stringWithFormat:@"Track %u", i + 1],
                             @"language": tag(stream, "language"), @"ass": @(ass),
                             @"packets": [NSMutableArray array]};
        }
        double origin = input->start_time == AV_NOPTS_VALUE ? 0 : (double)input->start_time / AV_TIME_BASE;
        // Local files only. Do not read an entire server stream a second time to find subtitles.
        NSUInteger bytes = 0;
        BOOL text = NO;
        for (NSDictionary *track in tracks.allValues) if (track[@"packets"]) text = YES;
        while (text && !atomic_load(&_cancelled) && av_read_frame(input, packet) >= 0) {
            @autoreleasepool {
                NSMutableArray *packets = tracks[@(packet->stream_index)][@"packets"];
                if (packets && packet->pts != AV_NOPTS_VALUE && packets.count < 100000) {
                    AVStream *stream = input->streams[packet->stream_index];
                    NSString *text = packetText(packet, stream->codecpar->codec_id);
                    if (text.length && packet->duration > 0) {
                        double unit = av_q2d(stream->time_base);
                        double start = packet->pts * unit - origin;
                        [packets addObject:@{@"start": @(start), @"end": @(start + packet->duration * unit), @"text": text}];
                        bytes += text.length;
                    }
                }
                av_packet_unref(packet);
            }
            if (bytes > 16000000) break;
        }
    }
    av_packet_free(&packet);
    avformat_close_input(&input);
    NSArray *keys = [tracks.allKeys sortedArrayUsingSelector:@selector(compare:)];
    return [tracks objectsForKeys:keys notFoundMarker:@{}];
}
@end
