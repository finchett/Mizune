#import "MizuneMedia.h"
#import <Vision/Vision.h>
#if TARGET_OS_IOS
@import Libavformat;
@import Libavcodec;
@import Libavutil;
#else
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#endif

// PGS, DVB and DVD subtitles arrive as palette indices. Composite them onto
// black before asking Vision to read each region, keeping the original timing.
static NSString *recognise(const AVSubtitleRect *rect, NSString *language) {
    if (rect->type != SUBTITLE_BITMAP || !rect->data[0] || !rect->data[1] ||
        rect->w < 1 || rect->h < 1 || rect->w > 8192 || rect->h > 4096 ||
        rect->linesize[0] < rect->w) return nil;
    const int margin = 12;
    size_t width = rect->w + margin * 2, height = rect->h + margin * 2;
    NSMutableData *storage = [NSMutableData dataWithLength:width * height];
    const uint32_t *palette = (uint32_t *)rect->data[1];
    for (int y = 0; y < rect->h; ++y) {
        const uint8_t *row = rect->data[0] + y * rect->linesize[0];
        uint8_t *output = (uint8_t *)storage.mutableBytes + (y + margin) * width + margin;
        for (int x = 0; x < rect->w; ++x) {
            if (row[x] >= rect->nb_colors) continue;
            uint32_t argb = palette[row[x]];
            unsigned light = ((argb >> 16) & 255) + ((argb >> 8) & 255) + (argb & 255);
            output[x] = (uint8_t)(light * (argb >> 24) / (3 * 255));
        }
    }
    CGColorSpaceRef grey = CGColorSpaceCreateDeviceGray();
    CGDataProviderRef provider = CGDataProviderCreateWithCFData((__bridge CFDataRef)storage);
    CGImageRef image = CGImageCreate(width, height, 8, 8, width, grey, (CGBitmapInfo)kCGImageAlphaNone,
                                     provider, NULL, false, kCGRenderingIntentDefault);
    CGDataProviderRelease(provider);
    CGColorSpaceRelease(grey);
    if (!image) return nil;
    VNRecognizeTextRequest *request = [VNRecognizeTextRequest new];
    request.recognitionLanguages = [language isEqualToString:@"ja"] ? @[@"ja-JP", @"en-US"] : @[@"en-US"];
    request.recognitionLevel = VNRequestTextRecognitionLevelAccurate;
    VNImageRequestHandler *handler = [[VNImageRequestHandler alloc] initWithCGImage:image options:@{}];
    CGImageRelease(image);
    if (![handler performRequests:@[request] error:nil]) return nil;
    NSMutableArray *lines = [NSMutableArray array];
    for (VNRecognizedTextObservation *line in request.results) {
        NSString *text = [line topCandidates:1].firstObject.string;
        if (text.length) [lines addObject:text];
    }
    return [lines componentsJoinedByString:@"\n"];
}

@implementation MZPictures
+ (void)read:(NSString *)path stream:(int)index language:(NSString *)language
        cancelled:(BOOL (^)(void))cancelled line:(void (^)(double, double, NSString *))line {
    AVFormatContext *input = NULL;
    AVCodecContext *decoder = NULL;
    AVPacket *packet = av_packet_alloc();
    AVDictionary *options = NULL;
    av_dict_set(&options, "protocol_whitelist", "file", 0);
    av_dict_set(&options, "format_whitelist", "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2", 0);
    int opened = avformat_open_input(&input, path.fileSystemRepresentation, NULL, &options);
    av_dict_free(&options);
    if (packet && opened >= 0 && avformat_find_stream_info(input, NULL) >= 0 && index >= 0 && index < input->nb_streams) {
        AVStream *stream = input->streams[index];
        const AVCodec *codec = avcodec_find_decoder(stream->codecpar->codec_id);
        if (codec && codec->type == AVMEDIA_TYPE_SUBTITLE) decoder = avcodec_alloc_context3(codec);
        if (decoder && avcodec_parameters_to_context(decoder, stream->codecpar) >= 0 &&
            avcodec_open2(decoder, codec, NULL) >= 0) {
            double origin = input->start_time == AV_NOPTS_VALUE ? 0 : (double)input->start_time / AV_TIME_BASE;
            double start = 0, end = 0;
            NSString *previous = nil;
            while (!cancelled() && av_read_frame(input, packet) >= 0) {
                @autoreleasepool {
                    if (packet->stream_index == index && packet->pts != AV_NOPTS_VALUE) {
                        AVSubtitle subtitle = {0};
                        int ready = 0;
                        if (avcodec_decode_subtitle2(decoder, &subtitle, &ready, packet) >= 0 && ready) {
                            double time = packet->pts * av_q2d(stream->time_base) - origin;
                            if (previous.length && time > start) line(start, MIN(end, time), previous);
                            NSMutableArray *regions = [NSMutableArray array];
                            for (unsigned i = 0; i < subtitle.num_rects && !cancelled(); ++i) {
                                NSString *text = recognise(subtitle.rects[i], language);
                                if (text.length) [regions addObject:text];
                            }
                            start = time + subtitle.start_display_time / 1000.0;
                            double duration = packet->duration * av_q2d(stream->time_base);
                            if (duration <= 0 && subtitle.end_display_time < 60000)
                                duration = subtitle.end_display_time / 1000.0;
                            end = time + (duration > 0 ? duration : 8);
                            previous = [regions componentsJoinedByString:@"\n"];
                        }
                        avsubtitle_free(&subtitle);
                    }
                    av_packet_unref(packet);
                }
            }
            if (previous.length && end > start && !cancelled()) line(start, end, previous);
        }
    }
    av_packet_free(&packet);
    avcodec_free_context(&decoder);
    avformat_close_input(&input);
}
@end
