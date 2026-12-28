#import <Foundation/Foundation.h>
#import <QuartzCore/CAMetalLayer.h>

NS_ASSUME_NONNULL_BEGIN

/// Keep all mpv and FFmpeg symbols inside the replaceable media framework.
@interface MZPlayer : NSObject
- (nullable instancetype)initWithLayer:(CAMetalLayer *)layer;
- (BOOL)stream:(NSURLRequest *)request;
- (BOOL)load:(NSString *)path;
- (nullable NSString *)read:(NSString *)name;
- (BOOL)write:(NSString *)name value:(NSString *)value;
- (nullable NSString *)playbackError;
- (BOOL)screenshot:(NSString *)path;
+ (BOOL)audio:(NSString *)path output:(NSString *)output track:(int)track
        start:(double)start end:(double)end wave:(BOOL)wave;
- (void)close;
@end

@interface MZThumbnail : NSObject
+ (nullable NSData *)jpeg:(NSString *)path position:(double)position duration:(double *)duration;
@end

@interface MZSubtitles : NSObject
- (NSArray<NSDictionary<NSString *, id> *> *)scan:(NSString *)path;
- (void)cancel;
@end

@interface MZPictures : NSObject
+ (void)read:(NSString *)path stream:(int)index language:(NSString *)language
        cancelled:(BOOL (^)(void))cancelled line:(void (^)(double, double, NSString *))line;
@end

NS_ASSUME_NONNULL_END
