#import "MizuneMedia.h"
#import <UIKit/UIKit.h>
@import Libavformat;
@import Libavcodec;
@import Libavutil;
@import Libswscale;

// A second, software-only decoder for local files. Seek to a nearby key frame
// so a library scroll does not decode the intervening episodes.
@implementation MZThumbnail
+ (NSData *)jpeg:(NSString *)path position:(double)position duration:(double *)duration {
    AVFormatContext *input = NULL;
    AVCodecContext *decoder = NULL;
    AVPacket *packet = av_packet_alloc();
    AVFrame *frame = av_frame_alloc();
    AVDictionary *options = NULL;
    NSData *result = nil;
    av_dict_set(&options, "protocol_whitelist", "file", 0);
    av_dict_set(&options, "format_whitelist", "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,avi,mpegts,flv,asf", 0);
    if (!packet || !frame || avformat_open_input(&input, path.fileSystemRepresentation, NULL, &options) < 0 ||
        avformat_find_stream_info(input, NULL) < 0) goto done;
    if (input->duration > 0) *duration = (double)input->duration / AV_TIME_BASE;

    const AVCodec *codec = NULL;
    int stream = av_find_best_stream(input, AVMEDIA_TYPE_VIDEO, -1, -1, &codec, 0);
    if (stream < 0 || !codec) goto done;
    decoder = avcodec_alloc_context3(codec);
    if (!decoder || avcodec_parameters_to_context(decoder, input->streams[stream]->codecpar) < 0) goto done;
    decoder->thread_count = 1;
    decoder->max_pixels = 8192 * 4320;
    if (avcodec_open2(decoder, codec, NULL) < 0) goto done;

    double time = position > 0 ? position : MIN(60, *duration * 0.18);
    int64_t origin = input->start_time == AV_NOPTS_VALUE ? 0 : input->start_time;
    if (time > 0) av_seek_frame(input, -1, origin + (int64_t)(time * AV_TIME_BASE), AVSEEK_FLAG_BACKWARD);
    for (int i = 0; i < 500 && av_read_frame(input, packet) >= 0; i++) {
        BOOL sent = packet->stream_index == stream && avcodec_send_packet(decoder, packet) >= 0;
        av_packet_unref(packet);
        if (!sent || avcodec_receive_frame(decoder, frame) < 0) continue;
        if (frame->width <= 0 || frame->height <= 0) break;
        double scale = MIN(640.0 / frame->width, 640.0 / frame->height);
        int width = MAX(1, round(frame->width * scale));
        int height = MAX(1, round(frame->height * scale));
        struct SwsContext *converter = sws_getContext(frame->width, frame->height, frame->format,
            width, height, AV_PIX_FMT_RGBA, SWS_BILINEAR, NULL, NULL, NULL);
        if (!converter) break;
        CGColorSpaceRef space = CGColorSpaceCreateDeviceRGB();
        CGContextRef context = CGBitmapContextCreate(NULL, width, height, 8, 0, space, (CGBitmapInfo)kCGImageAlphaNoneSkipLast);
        CGColorSpaceRelease(space);
        if (context) {
            uint8_t *planes[4] = {CGBitmapContextGetData(context)};
            int strides[4] = {(int)CGBitmapContextGetBytesPerRow(context)};
            if (sws_scale(converter, (const uint8_t *const *)frame->data, frame->linesize,
                          0, frame->height, planes, strides) > 0) {
                CGImageRef image = CGBitmapContextCreateImage(context);
                if (image) result = UIImageJPEGRepresentation([UIImage imageWithCGImage:image], 0.82);
                CGImageRelease(image);
            }
            CGContextRelease(context);
        }
        sws_freeContext(converter);
        break;
    }
done:
    av_dict_free(&options);
    av_frame_free(&frame);
    av_packet_free(&packet);
    avcodec_free_context(&decoder);
    avformat_close_input(&input);
    return result;
}
@end
