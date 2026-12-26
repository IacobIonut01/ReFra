/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 *
 * JNI bridge exposing libjxl's streaming low-memory decoder to Kotlin.
 *
 * Enables opening arbitrarily large JPEG XL images (both > 16384 px dimensions and multi-hundred-MB
 * compressed files) on Android without loading the compressed file into the Java heap or allocating
 * a full-resolution decoded pixel buffer in RAM:
 *  - Chunked file-descriptor input (128 KiB read buffer, zero Java ByteArray copy).
 *  - Instant header probe (dimensions, bit depth, animation, alpha) from the first few KiB.
 *  - Streaming downscaled decode via JxlDecoderSetImageOutCallback + skcms color management to sRGB
 *    (with optional kDC fast-path for thumbnails of large lossy VarDCT images).
 *  - Bounded-memory streaming tile emitter (producer-consumer backpressured queue) for disk-backed
 *    random-access region decoding at native 1:1 resolution.
 *
 * When HAVE_LIBJXL is not defined (an ABI without prebuilt jxlcodec libs), all entry points compile
 * as stubs reporting unavailable so Kotlin transparently falls back to JxlCoder.
 */

#include <jni.h>
#include <cstdint>
#include <cstdlib>
#include <cstring>

#ifdef HAVE_LIBJXL

#include <algorithm>
#include <array>
#include <atomic>
#include <condition_variable>
#include <deque>
#include <memory>
#include <mutex>
#include <thread>
#include <unordered_map>
#include <vector>
#include <unistd.h>

#include <android/bitmap.h>
#include <android/log.h>
#include <jxl/cms.h>
#include <jxl/decode.h>
#include <jxl/decode_cxx.h>
#include <jxl/thread_parallel_runner.h>
#include <jxl/thread_parallel_runner_cxx.h>

#define LOG_TAG "JxlStreamJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

constexpr size_t kInitialReadChunk = 128 * 1024;
constexpr size_t kMaxReadBuffer = 4 * 1024 * 1024;
constexpr size_t kProbeChunk = 16 * 1024;
constexpr size_t kRowLockStripes = 64;
constexpr size_t kMaxQueuedTiles = 8;

// RAII wrapper for a duplicated POSIX file descriptor.
struct ScopedFd {
    int fd = -1;

    explicit ScopedFd(int origFd) {
        if (origFd >= 0) {
            fd = dup(origFd);
            if (fd >= 0) {
                if (lseek(fd, 0, SEEK_SET) < 0) {
                    close(fd);
                    fd = -1;
                }
            }
        }
    }

    ~ScopedFd() {
        if (fd >= 0) close(fd);
    }

    ScopedFd(const ScopedFd &) = delete;
    ScopedFd &operator=(const ScopedFd &) = delete;

    bool valid() const { return fd >= 0; }
};

// Unified chunked reader over either a POSIX fd or an in-memory buffer.
class InputFeeder {
public:
    InputFeeder(int dupFd, size_t chunkSize)
            : fd_(dupFd), memData_(nullptr), memLen_(0), memPos_(0),
              buf_(chunkSize) {}

    InputFeeder(const uint8_t *data, size_t len, size_t chunkSize)
            : fd_(-1), memData_(data), memLen_(len), memPos_(0),
              buf_(std::min(len, chunkSize)) {}

    // Feeds the next chunk into [dec] after JXL_DEC_NEED_MORE_INPUT.
    // Returns false on I/O error or unrecoverable buffer saturation.
    bool feedMore(JxlDecoder *dec) {
        size_t remaining = 0;
        if (hasInput_) {
            remaining = JxlDecoderReleaseInput(dec);
            if (remaining > 0 && remaining < valid_) {
                memmove(buf_.data(), buf_.data() + (valid_ - remaining), remaining);
            }
            valid_ = remaining;
            hasInput_ = false;
        }

        if (eof_) {
            if (!closed_) {
                JxlDecoderCloseInput(dec);
                closed_ = true;
            }
            return remaining > 0;
        }

        if (valid_ == buf_.size()) {
            if (buf_.size() >= kMaxReadBuffer) {
                LOGE("Input buffer saturated at %zu bytes without decoder progress", buf_.size());
                return false;
            }
            buf_.resize(std::min(buf_.size() * 2, kMaxReadBuffer));
        }

        const size_t space = buf_.size() - valid_;
        ssize_t n = 0;
        if (fd_ >= 0) {
            do {
                n = read(fd_, buf_.data() + valid_, space);
            } while (n < 0 && errno == EINTR);
            if (n < 0) {
                LOGE("read() failed on fd=%d errno=%d", fd_, errno);
                return false;
            }
        } else {
            const size_t avail = memLen_ - memPos_;
            const size_t take = std::min(space, avail);
            if (take > 0) {
                memcpy(buf_.data() + valid_, memData_ + memPos_, take);
                memPos_ += take;
            }
            n = static_cast<ssize_t>(take);
        }

        if (n == 0) {
            eof_ = true;
            if (valid_ > 0) {
                if (JxlDecoderSetInput(dec, buf_.data(), valid_) != JXL_DEC_SUCCESS) {
                    return false;
                }
                hasInput_ = true;
            }
            JxlDecoderCloseInput(dec);
            closed_ = true;
            return true;
        }

        valid_ += static_cast<size_t>(n);
        if (JxlDecoderSetInput(dec, buf_.data(), valid_) != JXL_DEC_SUCCESS) {
            return false;
        }
        hasInput_ = true;
        return true;
    }

private:
    int fd_;
    const uint8_t *memData_;
    size_t memLen_;
    size_t memPos_;
    std::vector<uint8_t> buf_;
    size_t valid_ = 0;
    bool hasInput_ = false;
    bool eof_ = false;
    bool closed_ = false;
};

// Configures the decoder output profile to standard sRGB (or gray-sRGB for 1-channel sources)
// so embedded ICC profiles and linear/wide-gamut color encodings are accurately converted by skcms.
bool configureSrgbOutput(JxlDecoder *dec, const JxlBasicInfo &info) {
    JxlColorEncoding srgb{};
    srgb.color_space = (info.num_color_channels == 1)
                       ? JXL_COLOR_SPACE_GRAY
                       : JXL_COLOR_SPACE_RGB;
    srgb.white_point = JXL_WHITE_POINT_D65;
    srgb.primaries = JXL_PRIMARIES_SRGB;
    srgb.transfer_function = JXL_TRANSFER_FUNCTION_SRGB;
    srgb.rendering_intent = JXL_RENDERING_INTENT_PERCEPTUAL;
    if (JxlDecoderSetOutputColorProfile(dec, &srgb, nullptr, 0) != JXL_DEC_SUCCESS) {
        LOGW("JxlDecoderSetOutputColorProfile(sRGB) failed; continuing with decoder default");
        return false;
    }
    return true;
}

size_t chooseWorkerThreads(size_t srcW, size_t srcH) {
    const unsigned hw = std::thread::hardware_concurrency();
    const size_t cores = hw > 0 ? static_cast<size_t>(hw) : 2;
    // Cap at 6 workers so libjxl's per-thread low-memory pipeline rings stay compact on mobile
    // while leaving spare cores for the UI/compositor on 8-core devices.
    if (srcW * srcH < 256 * 256) return 1;
    return std::min<size_t>(cores, 6);
}

// Allocates a new ARGB_8888 Android Bitmap via JNI.
jobject createAndroidBitmap(JNIEnv *env, int width, int height) {
    if (width <= 0 || height <= 0) return nullptr;
    jclass bitmapCls = env->FindClass("android/graphics/Bitmap");
    if (bitmapCls == nullptr) return nullptr;
    jclass configCls = env->FindClass("android/graphics/Bitmap$Config");
    if (configCls == nullptr) {
        env->DeleteLocalRef(bitmapCls);
        return nullptr;
    }
    jfieldID argbField = env->GetStaticFieldID(
            configCls, "ARGB_8888", "Landroid/graphics/Bitmap$Config;");
    jmethodID createMethod = env->GetStaticMethodID(
            bitmapCls, "createBitmap",
            "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;");
    if (argbField == nullptr || createMethod == nullptr) {
        env->DeleteLocalRef(configCls);
        env->DeleteLocalRef(bitmapCls);
        return nullptr;
    }
    jobject config = env->GetStaticObjectField(configCls, argbField);
    jobject bitmap = env->CallStaticObjectMethod(bitmapCls, createMethod, width, height, config);
    env->DeleteLocalRef(config);
    env->DeleteLocalRef(configCls);
    env->DeleteLocalRef(bitmapCls);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return bitmap;
}

inline void writePixelToAndroidRgba(
        uint8_t *dst, uint8_t r, uint8_t g, uint8_t b, uint8_t a,
        bool hasAlpha, bool alreadyPremultiplied) {
    if (!hasAlpha) {
        dst[0] = r;
        dst[1] = g;
        dst[2] = b;
        dst[3] = 255;
    } else if (alreadyPremultiplied || a == 255) {
        dst[0] = r;
        dst[1] = g;
        dst[2] = b;
        dst[3] = a;
    } else if (a == 0) {
        dst[0] = 0;
        dst[1] = 0;
        dst[2] = 0;
        dst[3] = 0;
    } else {
        dst[0] = static_cast<uint8_t>((static_cast<uint32_t>(r) * a + 127u) / 255u);
        dst[1] = static_cast<uint8_t>((static_cast<uint32_t>(g) * a + 127u) / 255u);
        dst[2] = static_cast<uint8_t>((static_cast<uint32_t>(b) * a + 127u) / 255u);
        dst[3] = a;
    }
}

// Streaming box-filter downsampler (or direct copy when 1:1) driven from JxlImageOutCallback.
// Memory is strictly proportional to the output dimensions, never the full source image.
class DownscaleAccumulator {
public:
    bool init(size_t srcW, size_t srcH, size_t dstW, size_t dstH) {
        srcW_ = srcW;
        srcH_ = srcH;
        dstW_ = dstW;
        dstH_ = dstH;
        directCopy_ = (srcW == dstW && srcH == dstH);
        const size_t pixels = dstW * dstH;
        try {
            if (directCopy_) {
                directRgba_.assign(pixels * 4, 0);
            } else {
                // Use 16-bit bins when each output pixel covers at most 255 source pixels
                // (halving RAM for 2048px previews); otherwise use 32-bit bins.
                const size_t maxBinX = (srcW + dstW - 1) / dstW;
                const size_t maxBinY = (srcH + dstH - 1) / dstH;
                useU16_ = (maxBinX * maxBinY <= 255);
                if (useU16_) {
                    sum16_.assign(pixels * 4, 0);
                    cnt16_.assign(pixels, 0);
                } else {
                    sum32_.assign(pixels * 4, 0);
                    cnt32_.assign(pixels, 0);
                }
            }
        } catch (...) {
            LOGE("DownscaleAccumulator OOM for %zux%zu", dstW, dstH);
            return false;
        }
        receivedPixels_.store(0, std::memory_order_relaxed);
        return true;
    }

    void reset() {
        if (directCopy_) {
            std::fill(directRgba_.begin(), directRgba_.end(), 0);
        } else if (useU16_) {
            std::fill(sum16_.begin(), sum16_.end(), 0);
            std::fill(cnt16_.begin(), cnt16_.end(), 0);
        } else {
            std::fill(sum32_.begin(), sum32_.end(), 0);
            std::fill(cnt32_.begin(), cnt32_.end(), 0);
        }
        receivedPixels_.store(0, std::memory_order_relaxed);
    }

    void addStripe(size_t x, size_t y, size_t numPixels, const uint8_t *rgba) {
        if (y >= srcH_ || x >= srcW_ || numPixels == 0) return;
        const size_t clamped = std::min(numPixels, srcW_ - x);
        receivedPixels_.fetch_add(clamped, std::memory_order_relaxed);

        if (directCopy_) {
            uint8_t *dst = directRgba_.data() + (y * dstW_ + x) * 4;
            memcpy(dst, rgba, clamped * 4);
            return;
        }

        const size_t dy = static_cast<size_t>(
                (static_cast<uint64_t>(y) * dstH_) / srcH_);
        if (dy >= dstH_) return;
        const size_t rowBase = dy * dstW_;
        std::lock_guard<std::mutex> guard(rowLocks_[dy & (kRowLockStripes - 1)]);

        if (useU16_) {
            uint16_t *sums = sum16_.data() + rowBase * 4;
            uint16_t *cnts = cnt16_.data() + rowBase;
            for (size_t i = 0; i < clamped; ++i) {
                const size_t dx = static_cast<size_t>(
                        (static_cast<uint64_t>(x + i) * dstW_) / srcW_);
                if (dx >= dstW_) continue;
                const uint8_t *p = rgba + i * 4;
                uint16_t *s = sums + dx * 4;
                s[0] += p[0];
                s[1] += p[1];
                s[2] += p[2];
                s[3] += p[3];
                cnts[dx] += 1;
            }
        } else {
            uint32_t *sums = sum32_.data() + rowBase * 4;
            uint32_t *cnts = cnt32_.data() + rowBase;
            for (size_t i = 0; i < clamped; ++i) {
                const size_t dx = static_cast<size_t>(
                        (static_cast<uint64_t>(x + i) * dstW_) / srcW_);
                if (dx >= dstW_) continue;
                const uint8_t *p = rgba + i * 4;
                uint32_t *s = sums + dx * 4;
                s[0] += p[0];
                s[1] += p[1];
                s[2] += p[2];
                s[3] += p[3];
                cnts[dx] += 1;
            }
        }
    }

    uint64_t receivedPixels() const {
        return receivedPixels_.load(std::memory_order_relaxed);
    }

    size_t dstWidth() const { return dstW_; }
    size_t dstHeight() const { return dstH_; }

    jobject toBitmap(JNIEnv *env, bool hasAlpha, bool alreadyPremultiplied) const {
        jobject bitmap = createAndroidBitmap(env, static_cast<int>(dstW_), static_cast<int>(dstH_));
        if (bitmap == nullptr) return nullptr;

        AndroidBitmapInfo bmpInfo{};
        if (AndroidBitmap_getInfo(env, bitmap, &bmpInfo) != ANDROID_BITMAP_RESULT_SUCCESS) {
            env->DeleteLocalRef(bitmap);
            return nullptr;
        }
        void *locked = nullptr;
        if (AndroidBitmap_lockPixels(env, bitmap, &locked) != ANDROID_BITMAP_RESULT_SUCCESS ||
            locked == nullptr) {
            env->DeleteLocalRef(bitmap);
            return nullptr;
        }

        auto *base = static_cast<uint8_t *>(locked);
        for (size_t y = 0; y < dstH_; ++y) {
            uint8_t *dstRow = base + y * bmpInfo.stride;
            const size_t rowBase = y * dstW_;
            if (directCopy_) {
                const uint8_t *srcRow = directRgba_.data() + rowBase * 4;
                for (size_t x = 0; x < dstW_; ++x) {
                    const uint8_t *p = srcRow + x * 4;
                    writePixelToAndroidRgba(
                            dstRow + x * 4, p[0], p[1], p[2], p[3],
                            hasAlpha, alreadyPremultiplied);
                }
            } else if (useU16_) {
                const uint16_t *sums = sum16_.data() + rowBase * 4;
                const uint16_t *cnts = cnt16_.data() + rowBase;
                for (size_t x = 0; x < dstW_; ++x) {
                    const uint32_t c = cnts[x];
                    if (c == 0) {
                        writePixelToAndroidRgba(dstRow + x * 4, 0, 0, 0, 255, hasAlpha, true);
                    } else {
                        const uint32_t half = c >> 1;
                        const uint16_t *s = sums + x * 4;
                        const uint8_t r = static_cast<uint8_t>((s[0] + half) / c);
                        const uint8_t g = static_cast<uint8_t>((s[1] + half) / c);
                        const uint8_t b = static_cast<uint8_t>((s[2] + half) / c);
                        const uint8_t a = static_cast<uint8_t>((s[3] + half) / c);
                        writePixelToAndroidRgba(
                                dstRow + x * 4, r, g, b, a, hasAlpha, alreadyPremultiplied);
                    }
                }
            } else {
                const uint32_t *sums = sum32_.data() + rowBase * 4;
                const uint32_t *cnts = cnt32_.data() + rowBase;
                for (size_t x = 0; x < dstW_; ++x) {
                    const uint32_t c = cnts[x];
                    if (c == 0) {
                        writePixelToAndroidRgba(dstRow + x * 4, 0, 0, 0, 255, hasAlpha, true);
                    } else {
                        const uint32_t half = c >> 1;
                        const uint32_t *s = sums + x * 4;
                        const uint8_t r = static_cast<uint8_t>((s[0] + half) / c);
                        const uint8_t g = static_cast<uint8_t>((s[1] + half) / c);
                        const uint8_t b = static_cast<uint8_t>((s[2] + half) / c);
                        const uint8_t a = static_cast<uint8_t>((s[3] + half) / c);
                        writePixelToAndroidRgba(
                                dstRow + x * 4, r, g, b, a, hasAlpha, alreadyPremultiplied);
                    }
                }
            }
        }

        AndroidBitmap_unlockPixels(env, bitmap);
        return bitmap;
    }

private:
    size_t srcW_ = 0;
    size_t srcH_ = 0;
    size_t dstW_ = 0;
    size_t dstH_ = 0;
    bool directCopy_ = false;
    bool useU16_ = false;
    std::vector<uint8_t> directRgba_;
    std::vector<uint16_t> sum16_;
    std::vector<uint16_t> cnt16_;
    std::vector<uint32_t> sum32_;
    std::vector<uint32_t> cnt32_;
    std::array<std::mutex, kRowLockStripes> rowLocks_;
    std::atomic<uint64_t> receivedPixels_{0};
};

// Computes aspect-preserving target dimensions bounded by (reqW, reqH) and never upscaling.
void computeTargetDims(
        size_t srcW, size_t srcH, int reqW, int reqH, size_t &outW, size_t &outH) {
    if (reqW <= 0 && reqH <= 0) {
        outW = srcW;
        outH = srcH;
        return;
    }
    const double sx = reqW > 0 ? static_cast<double>(reqW) / static_cast<double>(srcW) : 1.0;
    const double sy = reqH > 0 ? static_cast<double>(reqH) / static_cast<double>(srcH) : 1.0;
    const double scale = std::min(1.0, std::min(sx, sy));
    outW = std::max<size_t>(1, static_cast<size_t>(static_cast<double>(srcW) * scale + 0.5));
    outH = std::max<size_t>(1, static_cast<size_t>(static_cast<double>(srcH) * scale + 0.5));
}

// Header-only probe returning [width, height, bitsPerSample, isAnimated, hasAlpha].
jintArray probeImpl(JNIEnv *env, InputFeeder &feeder) {
    auto dec = JxlDecoderMake(nullptr);
    if (!dec) return nullptr;
    if (JxlDecoderSetKeepOrientation(dec.get(), JXL_FALSE) != JXL_DEC_SUCCESS) return nullptr;
    if (JxlDecoderSubscribeEvents(dec.get(), JXL_DEC_BASIC_INFO) != JXL_DEC_SUCCESS) return nullptr;

    JxlBasicInfo info{};
    bool gotInfo = false;
    while (!gotInfo) {
        const JxlDecoderStatus status = JxlDecoderProcessInput(dec.get());
        if (status == JXL_DEC_NEED_MORE_INPUT) {
            if (!feeder.feedMore(dec.get())) break;
        } else if (status == JXL_DEC_BASIC_INFO) {
            if (JxlDecoderGetBasicInfo(dec.get(), &info) == JXL_DEC_SUCCESS) {
                gotInfo = true;
            }
            break;
        } else if (status == JXL_DEC_ERROR || status == JXL_DEC_SUCCESS) {
            break;
        }
    }

    if (!gotInfo || info.xsize == 0 || info.ysize == 0) return nullptr;

    jint result[5] = {
            static_cast<jint>(info.xsize),
            static_cast<jint>(info.ysize),
            static_cast<jint>(info.bits_per_sample),
            info.have_animation ? 1 : 0,
            info.alpha_bits > 0 ? 1 : 0,
    };
    jintArray arr = env->NewIntArray(5);
    if (arr == nullptr) return nullptr;
    env->SetIntArrayRegion(arr, 0, 5, result);
    return arr;
}

// Streaming downscaled decode into an ARGB_8888 Android Bitmap.
jobject decodeSampledImpl(
        JNIEnv *env, InputFeeder &feeder, int reqW, int reqH, bool fastDc) {
    auto dec = JxlDecoderMake(nullptr);
    if (!dec) return nullptr;

    if (JxlDecoderSetKeepOrientation(dec.get(), JXL_FALSE) != JXL_DEC_SUCCESS) return nullptr;
    if (JxlDecoderSetCoalescing(dec.get(), JXL_TRUE) != JXL_DEC_SUCCESS) return nullptr;
    const JxlCmsInterface *cms = JxlGetDefaultCms();
    if (cms != nullptr) {
        JxlDecoderSetCms(dec.get(), *cms);
    }

    int events = JXL_DEC_BASIC_INFO | JXL_DEC_COLOR_ENCODING | JXL_DEC_FRAME | JXL_DEC_FULL_IMAGE;
    if (fastDc) {
        events |= JXL_DEC_FRAME_PROGRESSION;
        JxlDecoderSetProgressiveDetail(dec.get(), kDC);
    }
    if (JxlDecoderSubscribeEvents(dec.get(), events) != JXL_DEC_SUCCESS) return nullptr;

    JxlThreadParallelRunnerPtr runner;
    JxlBasicInfo info{};
    bool hasInfo = false;
    bool callbackSet = false;
    bool allowFastDcFlush = false;
    bool decodedOk = false;
    DownscaleAccumulator accum;
    uint64_t expectedPixels = 0;

    auto imageOutCb = [](void *opaque, size_t x, size_t y, size_t numPixels, const void *pixels) {
        auto *acc = static_cast<DownscaleAccumulator *>(opaque);
        acc->addStripe(x, y, numPixels, static_cast<const uint8_t *>(pixels));
    };

    while (true) {
        const JxlDecoderStatus status = JxlDecoderProcessInput(dec.get());
        if (status == JXL_DEC_NEED_MORE_INPUT) {
            if (!feeder.feedMore(dec.get())) break;
        } else if (status == JXL_DEC_BASIC_INFO) {
            if (JxlDecoderGetBasicInfo(dec.get(), &info) != JXL_DEC_SUCCESS ||
                info.xsize == 0 || info.ysize == 0) {
                break;
            }
            hasInfo = true;
            expectedPixels = static_cast<uint64_t>(info.xsize) * static_cast<uint64_t>(info.ysize);
            size_t dstW = 0;
            size_t dstH = 0;
            computeTargetDims(info.xsize, info.ysize, reqW, reqH, dstW, dstH);
            if (!accum.init(info.xsize, info.ysize, dstW, dstH)) break;

            // Only accept a 1:8 DC shortcut when the requested output is <= 1/8 of the source.
            allowFastDcFlush = fastDc && (dstW * 8 <= info.xsize) && (dstH * 8 <= info.ysize);

            const size_t threads = chooseWorkerThreads(info.xsize, info.ysize);
            if (threads > 1) {
                runner = JxlThreadParallelRunnerMake(nullptr, threads);
                if (runner) {
                    JxlDecoderSetParallelRunner(
                            dec.get(), JxlThreadParallelRunner, runner.get());
                }
            }
        } else if (status == JXL_DEC_COLOR_ENCODING) {
            if (hasInfo) {
                configureSrgbOutput(dec.get(), info);
            }
        } else if (status == JXL_DEC_NEED_IMAGE_OUT_BUFFER) {
            if (!hasInfo) break;
            JxlPixelFormat fmt{};
            fmt.num_channels = 4;
            fmt.data_type = JXL_TYPE_UINT8;
            fmt.endianness = JXL_NATIVE_ENDIAN;
            fmt.align = 0;
            if (JxlDecoderSetImageOutCallback(dec.get(), &fmt, imageOutCb, &accum) !=
                JXL_DEC_SUCCESS) {
                LOGE("JxlDecoderSetImageOutCallback failed");
                break;
            }
            callbackSet = true;
        } else if (status == JXL_DEC_FRAME_PROGRESSION) {
            if (allowFastDcFlush && callbackSet) {
                accum.reset();
                if (JxlDecoderFlushImage(dec.get()) == JXL_DEC_SUCCESS &&
                    accum.receivedPixels() >= expectedPixels) {
                    decodedOk = true;
                    break;
                }
                // Incomplete flush (e.g. non-progressive modular stream): discard partial pixels
                // and let the decoder finish the full frame cleanly.
                accum.reset();
                allowFastDcFlush = false;
            }
        } else if (status == JXL_DEC_FULL_IMAGE) {
            decodedOk = callbackSet && accum.receivedPixels() > 0;
            break;
        } else if (status == JXL_DEC_SUCCESS) {
            break;
        } else if (status == JXL_DEC_ERROR) {
            LOGE("libjxl decode error in decodeSampled");
            break;
        }
    }

    if (!decodedOk) return nullptr;
    return accum.toBitmap(env, info.alpha_bits > 0, info.alpha_premultiplied != 0);
}

// Completed tile pushed from the background libjxl decoder thread to the JNI consumer thread.
struct CompletedTile {
    int tx = 0;
    int ty = 0;
    int w = 0;
    int h = 0;
    std::vector<uint8_t> rgba;
};

struct ActiveTile {
    int tx = 0;
    int ty = 0;
    int w = 0;
    int h = 0;
    size_t pixelsReceived = 0;
    size_t totalPixels = 0;
    std::vector<uint8_t> rgba;
};

struct TileStreamContext {
    size_t srcW = 0;
    size_t srcH = 0;
    size_t tileSize = 512;
    size_t cols = 0;
    size_t rows = 0;
    bool hasAlpha = false;
    bool alreadyPremultiplied = false;

    bool buildOverview = false;
    DownscaleAccumulator overview;

    std::mutex activeMutex;
    std::unordered_map<uint64_t, std::unique_ptr<ActiveTile>> activeTiles;

    std::mutex queueMutex;
    std::condition_variable cvNotEmpty;
    std::condition_variable cvNotFull;
    std::deque<CompletedTile> completedQueue;

    std::atomic<bool> cancelled{false};
    bool producerDone = false;
    bool decodeOk = false;

    void pushCompleted(CompletedTile &&tile) {
        std::unique_lock<std::mutex> lk(queueMutex);
        cvNotFull.wait(lk, [&] {
            return completedQueue.size() < kMaxQueuedTiles || cancelled.load(std::memory_order_acquire);
        });
        if (cancelled.load(std::memory_order_acquire)) return;
        completedQueue.push_back(std::move(tile));
        lk.unlock();
        cvNotEmpty.notify_one();
    }

    void flushRemainingActiveTiles() {
        std::vector<CompletedTile> leftover;
        {
            std::lock_guard<std::mutex> lk(activeMutex);
            leftover.reserve(activeTiles.size());
            for (auto &kv : activeTiles) {
                auto &t = kv.second;
                if (t && t->pixelsReceived > 0) {
                    leftover.push_back(CompletedTile{t->tx, t->ty, t->w, t->h, std::move(t->rgba)});
                }
            }
            activeTiles.clear();
        }
        for (auto &ct : leftover) {
            if (cancelled.load(std::memory_order_acquire)) break;
            pushCompleted(std::move(ct));
        }
    }

    void onStripe(size_t x, size_t y, size_t numPixels, const uint8_t *rgba) {
        if (cancelled.load(std::memory_order_acquire)) return;
        if (y >= srcH || x >= srcW || numPixels == 0) return;
        const size_t clamped = std::min(numPixels, srcW - x);

        if (buildOverview) {
            overview.addStripe(x, y, clamped, rgba);
        }

        const size_t ty = y / tileSize;
        const size_t localY = y - ty * tileSize;
        const size_t tileH = std::min(tileSize, srcH - ty * tileSize);

        size_t offset = 0;
        while (offset < clamped) {
            if (cancelled.load(std::memory_order_acquire)) return;
            const size_t curX = x + offset;
            const size_t tx = curX / tileSize;
            const size_t localX = curX - tx * tileSize;
            const size_t tileW = std::min(tileSize, srcW - tx * tileSize);
            const size_t seg = std::min(clamped - offset, tileW - localX);
            const uint64_t key = (static_cast<uint64_t>(ty) << 32) | static_cast<uint64_t>(tx);

            std::unique_ptr<ActiveTile> finished;
            {
                std::lock_guard<std::mutex> lk(activeMutex);
                auto it = activeTiles.find(key);
                if (it == activeTiles.end()) {
                    auto tile = std::make_unique<ActiveTile>();
                    tile->tx = static_cast<int>(tx);
                    tile->ty = static_cast<int>(ty);
                    tile->w = static_cast<int>(tileW);
                    tile->h = static_cast<int>(tileH);
                    tile->totalPixels = tileW * tileH;
                    try {
                        tile->rgba.resize(tile->totalPixels * 4);
                    } catch (...) {
                        LOGE("OOM allocating tile (%zu,%zu)", tx, ty);
                        cancelled.store(true, std::memory_order_release);
                        return;
                    }
                    it = activeTiles.emplace(key, std::move(tile)).first;
                }
                ActiveTile *t = it->second.get();
                uint8_t *dst = t->rgba.data() + (localY * tileW + localX) * 4;
                memcpy(dst, rgba + offset * 4, seg * 4);
                t->pixelsReceived += seg;
                if (t->pixelsReceived >= t->totalPixels) {
                    finished = std::move(it->second);
                    activeTiles.erase(it);
                }
            }

            if (finished) {
                pushCompleted(CompletedTile{
                        finished->tx, finished->ty, finished->w, finished->h,
                        std::move(finished->rgba)
                });
            }
            offset += seg;
        }
    }
};

bool copyRgbaIntoBitmap(
        JNIEnv *env, jobject bitmap, int w, int h, const uint8_t *rgba,
        bool hasAlpha, bool alreadyPremultiplied) {
    AndroidBitmapInfo bmpInfo{};
    if (AndroidBitmap_getInfo(env, bitmap, &bmpInfo) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return false;
    }
    void *locked = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &locked) != ANDROID_BITMAP_RESULT_SUCCESS ||
        locked == nullptr) {
        return false;
    }
    auto *base = static_cast<uint8_t *>(locked);
    for (int y = 0; y < h; ++y) {
        uint8_t *dstRow = base + static_cast<size_t>(y) * bmpInfo.stride;
        const uint8_t *srcRow = rgba + static_cast<size_t>(y) * static_cast<size_t>(w) * 4;
        if (!hasAlpha) {
            for (int x = 0; x < w; ++x) {
                const uint8_t *p = srcRow + x * 4;
                uint8_t *d = dstRow + x * 4;
                d[0] = p[0];
                d[1] = p[1];
                d[2] = p[2];
                d[3] = 255;
            }
        } else {
            for (int x = 0; x < w; ++x) {
                const uint8_t *p = srcRow + x * 4;
                writePixelToAndroidRgba(
                        dstRow + x * 4, p[0], p[1], p[2], p[3], true, alreadyPremultiplied);
            }
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return true;
}

jboolean streamTilesImpl(
        JNIEnv *env, InputFeeder &feeder, int requestedTileSize, int overviewMaxDim, jobject sink) {
    if (sink == nullptr) return JNI_FALSE;

    jclass sinkCls = env->GetObjectClass(sink);
    if (sinkCls == nullptr) return JNI_FALSE;
    jmethodID onHeaderMethod = env->GetMethodID(sinkCls, "onHeader", "(IIIIZ)V");
    jmethodID onTileMethod = env->GetMethodID(
            sinkCls, "onTile", "(IIIILandroid/graphics/Bitmap;)V");
    jmethodID onOverviewMethod = env->GetMethodID(
            sinkCls, "onOverview", "(Landroid/graphics/Bitmap;)V");
    jmethodID isCancelledMethod = env->GetMethodID(sinkCls, "isCancelled", "()Z");
    env->DeleteLocalRef(sinkCls);
    if (onHeaderMethod == nullptr || onTileMethod == nullptr ||
        onOverviewMethod == nullptr || isCancelledMethod == nullptr) {
        return JNI_FALSE;
    }

    const size_t tileSize = static_cast<size_t>(std::clamp(requestedTileSize, 128, 1024));
    TileStreamContext ctx;
    ctx.tileSize = tileSize;

    // Header synchronization between producer thread and JNI thread so onHeader() runs on the
    // JNI thread before any onTile() callback.
    std::mutex headerMutex;
    std::condition_variable headerCv;
    bool headerReady = false;
    bool headerOk = false;

    std::thread producer([&]() {
        auto finishProducer = [&](bool ok) {
            {
                std::lock_guard<std::mutex> hlk(headerMutex);
                if (!headerReady) {
                    headerReady = true;
                    headerOk = false;
                }
            }
            headerCv.notify_one();

            if (ok && !ctx.cancelled.load(std::memory_order_acquire)) {
                ctx.flushRemainingActiveTiles();
            }
            {
                std::lock_guard<std::mutex> lk(ctx.queueMutex);
                ctx.decodeOk = ok && !ctx.cancelled.load(std::memory_order_acquire);
                ctx.producerDone = true;
            }
            ctx.cvNotEmpty.notify_one();
        };

        auto dec = JxlDecoderMake(nullptr);
        if (!dec) {
            finishProducer(false);
            return;
        }
        if (JxlDecoderSetKeepOrientation(dec.get(), JXL_FALSE) != JXL_DEC_SUCCESS ||
            JxlDecoderSetCoalescing(dec.get(), JXL_TRUE) != JXL_DEC_SUCCESS) {
            finishProducer(false);
            return;
        }
        const JxlCmsInterface *cms = JxlGetDefaultCms();
        if (cms != nullptr) {
            JxlDecoderSetCms(dec.get(), *cms);
        }
        const int events = JXL_DEC_BASIC_INFO | JXL_DEC_COLOR_ENCODING |
                           JXL_DEC_FRAME | JXL_DEC_FULL_IMAGE;
        if (JxlDecoderSubscribeEvents(dec.get(), events) != JXL_DEC_SUCCESS) {
            finishProducer(false);
            return;
        }

        JxlThreadParallelRunnerPtr runner;
        JxlBasicInfo info{};
        bool hasInfo = false;
        bool fullDone = false;

        auto cb = [](void *opaque, size_t x, size_t y, size_t numPixels, const void *pixels) {
            auto *c = static_cast<TileStreamContext *>(opaque);
            c->onStripe(x, y, numPixels, static_cast<const uint8_t *>(pixels));
        };

        while (!ctx.cancelled.load(std::memory_order_acquire)) {
            const JxlDecoderStatus status = JxlDecoderProcessInput(dec.get());
            if (status == JXL_DEC_NEED_MORE_INPUT) {
                if (!feeder.feedMore(dec.get())) break;
            } else if (status == JXL_DEC_BASIC_INFO) {
                if (JxlDecoderGetBasicInfo(dec.get(), &info) != JXL_DEC_SUCCESS ||
                    info.xsize == 0 || info.ysize == 0) {
                    break;
                }
                hasInfo = true;
                ctx.srcW = info.xsize;
                ctx.srcH = info.ysize;
                ctx.cols = (ctx.srcW + tileSize - 1) / tileSize;
                ctx.rows = (ctx.srcH + tileSize - 1) / tileSize;
                ctx.hasAlpha = info.alpha_bits > 0;
                ctx.alreadyPremultiplied = info.alpha_premultiplied != 0;

                if (overviewMaxDim > 0) {
                    size_t ovW = 0;
                    size_t ovH = 0;
                    computeTargetDims(ctx.srcW, ctx.srcH, overviewMaxDim, overviewMaxDim, ovW, ovH);
                    ctx.buildOverview = ctx.overview.init(ctx.srcW, ctx.srcH, ovW, ovH);
                }

                const size_t threads = chooseWorkerThreads(ctx.srcW, ctx.srcH);
                if (threads > 1) {
                    runner = JxlThreadParallelRunnerMake(nullptr, threads);
                    if (runner) {
                        JxlDecoderSetParallelRunner(
                                dec.get(), JxlThreadParallelRunner, runner.get());
                    }
                }

                {
                    std::lock_guard<std::mutex> hlk(headerMutex);
                    headerReady = true;
                    headerOk = true;
                }
                headerCv.notify_one();
            } else if (status == JXL_DEC_COLOR_ENCODING) {
                if (hasInfo) configureSrgbOutput(dec.get(), info);
            } else if (status == JXL_DEC_NEED_IMAGE_OUT_BUFFER) {
                if (!hasInfo) break;
                JxlPixelFormat fmt{};
                fmt.num_channels = 4;
                fmt.data_type = JXL_TYPE_UINT8;
                fmt.endianness = JXL_NATIVE_ENDIAN;
                fmt.align = 0;
                if (JxlDecoderSetImageOutCallback(dec.get(), &fmt, cb, &ctx) != JXL_DEC_SUCCESS) {
                    LOGE("JxlDecoderSetImageOutCallback failed in streamTiles");
                    break;
                }
            } else if (status == JXL_DEC_FULL_IMAGE) {
                fullDone = true;
                break;
            } else if (status == JXL_DEC_SUCCESS || status == JXL_DEC_ERROR) {
                if (status == JXL_DEC_ERROR) LOGE("libjxl decode error in streamTiles");
                break;
            }
        }

        finishProducer(fullDone);
    });

    // Wait for header before invoking Kotlin callbacks.
    {
        std::unique_lock<std::mutex> hlk(headerMutex);
        headerCv.wait(hlk, [&] { return headerReady; });
    }

    jobject fullTileBitmap = nullptr;
    bool jniError = false;

    if (headerOk) {
        env->CallVoidMethod(
                sink, onHeaderMethod,
                static_cast<jint>(ctx.srcW),
                static_cast<jint>(ctx.srcH),
                static_cast<jint>(ctx.tileSize),
                static_cast<jint>(ctx.cols),
                ctx.hasAlpha ? JNI_TRUE : JNI_FALSE);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            jniError = true;
            ctx.cancelled.store(true, std::memory_order_release);
            ctx.cvNotFull.notify_all();
        }
    }

    if (headerOk && !jniError) {
        fullTileBitmap = createAndroidBitmap(
                env, static_cast<int>(tileSize), static_cast<int>(tileSize));
        while (true) {
            CompletedTile tile;
            {
                std::unique_lock<std::mutex> lk(ctx.queueMutex);
                ctx.cvNotEmpty.wait(lk, [&] {
                    return !ctx.completedQueue.empty() || ctx.producerDone;
                });
                if (ctx.completedQueue.empty()) {
                    break;
                }
                tile = std::move(ctx.completedQueue.front());
                ctx.completedQueue.pop_front();
                lk.unlock();
                ctx.cvNotFull.notify_one();
            }

            if (env->CallBooleanMethod(sink, isCancelledMethod) == JNI_TRUE ||
                env->ExceptionCheck()) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                ctx.cancelled.store(true, std::memory_order_release);
                ctx.cvNotFull.notify_all();
                break;
            }

            const bool isFullTile = (tile.w == static_cast<int>(tileSize) &&
                                     tile.h == static_cast<int>(tileSize) &&
                                     fullTileBitmap != nullptr);
            jobject targetBmp = isFullTile
                                ? fullTileBitmap
                                : createAndroidBitmap(env, tile.w, tile.h);
            if (targetBmp == nullptr) {
                jniError = true;
                ctx.cancelled.store(true, std::memory_order_release);
                ctx.cvNotFull.notify_all();
                break;
            }

            const bool copied = copyRgbaIntoBitmap(
                    env, targetBmp, tile.w, tile.h, tile.rgba.data(),
                    ctx.hasAlpha, ctx.alreadyPremultiplied);
            if (copied) {
                env->CallVoidMethod(
                        sink, onTileMethod, tile.tx, tile.ty, tile.w, tile.h, targetBmp);
            }
            if (!isFullTile) {
                // Recycle transient edge-tile bitmap promptly to avoid GC pressure.
                jclass bmpCls = env->GetObjectClass(targetBmp);
                jmethodID recycleMid = env->GetMethodID(bmpCls, "recycle", "()V");
                if (recycleMid != nullptr) env->CallVoidMethod(targetBmp, recycleMid);
                env->DeleteLocalRef(bmpCls);
                env->DeleteLocalRef(targetBmp);
            }
            if (!copied || env->ExceptionCheck()) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                jniError = true;
                ctx.cancelled.store(true, std::memory_order_release);
                ctx.cvNotFull.notify_all();
                break;
            }
        }
    }

    if (fullTileBitmap != nullptr) {
        jclass bmpCls = env->GetObjectClass(fullTileBitmap);
        jmethodID recycleMid = env->GetMethodID(bmpCls, "recycle", "()V");
        if (recycleMid != nullptr) env->CallVoidMethod(fullTileBitmap, recycleMid);
        env->DeleteLocalRef(bmpCls);
        env->DeleteLocalRef(fullTileBitmap);
    }

    // Always join the background decoder thread before returning so feeder and ctx stay alive.
    ctx.cvNotFull.notify_all();
    producer.join();

    if (jniError || !ctx.decodeOk || ctx.cancelled.load(std::memory_order_acquire)) {
        return JNI_FALSE;
    }

    if (ctx.buildOverview) {
        jobject ovBmp = ctx.overview.toBitmap(env, ctx.hasAlpha, ctx.alreadyPremultiplied);
        if (ovBmp != nullptr) {
            env->CallVoidMethod(sink, onOverviewMethod, ovBmp);
            env->DeleteLocalRef(ovBmp);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                return JNI_FALSE;
            }
        }
    }

    return JNI_TRUE;
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeSelfTest(JNIEnv *, jclass) {
    return JNI_TRUE;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeProbeFd(
        JNIEnv *env, jclass, jint fd) {
    ScopedFd dupFd(fd);
    if (!dupFd.valid()) return nullptr;
    InputFeeder feeder(dupFd.fd, kProbeChunk);
    return probeImpl(env, feeder);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeProbeBytes(
        JNIEnv *env, jclass, jbyteArray data, jint length) {
    if (data == nullptr || length <= 0) return nullptr;
    const jsize arrLen = env->GetArrayLength(data);
    const size_t useLen = static_cast<size_t>(std::min(arrLen, length));
    std::vector<uint8_t> copy(useLen);
    env->GetByteArrayRegion(data, 0, static_cast<jsize>(useLen),
                            reinterpret_cast<jbyte *>(copy.data()));
    InputFeeder feeder(copy.data(), useLen, kProbeChunk);
    return probeImpl(env, feeder);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeDecodeSampledFd(
        JNIEnv *env, jclass, jint fd, jint targetW, jint targetH, jboolean fastDc) {
    ScopedFd dupFd(fd);
    if (!dupFd.valid()) return nullptr;
    InputFeeder feeder(dupFd.fd, kInitialReadChunk);
    return decodeSampledImpl(env, feeder, targetW, targetH, fastDc == JNI_TRUE);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeDecodeSampledBytes(
        JNIEnv *env, jclass, jbyteArray data, jint targetW, jint targetH, jboolean fastDc) {
    if (data == nullptr) return nullptr;
    const jsize len = env->GetArrayLength(data);
    if (len <= 0) return nullptr;
    std::vector<uint8_t> copy(static_cast<size_t>(len));
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte *>(copy.data()));
    InputFeeder feeder(copy.data(), copy.size(), kInitialReadChunk);
    return decodeSampledImpl(env, feeder, targetW, targetH, fastDc == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeStreamTilesFd(
        JNIEnv *env, jclass, jint fd, jint tileSize, jint overviewMaxDim, jobject sink) {
    ScopedFd dupFd(fd);
    if (!dupFd.valid()) return JNI_FALSE;
    InputFeeder feeder(dupFd.fd, kInitialReadChunk);
    return streamTilesImpl(env, feeder, tileSize, overviewMaxDim, sink);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeStreamTilesBytes(
        JNIEnv *env, jclass, jbyteArray data, jint tileSize, jint overviewMaxDim, jobject sink) {
    if (data == nullptr) return JNI_FALSE;
    const jsize len = env->GetArrayLength(data);
    if (len <= 0) return JNI_FALSE;
    std::vector<uint8_t> copy(static_cast<size_t>(len));
    env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte *>(copy.data()));
    InputFeeder feeder(copy.data(), copy.size(), kInitialReadChunk);
    return streamTilesImpl(env, feeder, tileSize, overviewMaxDim, sink);
}

#else // !HAVE_LIBJXL — stubs so the .so still loads and Kotlin falls back to JxlCoder.

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeSelfTest(JNIEnv *, jclass) {
    return JNI_FALSE;
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeProbeFd(JNIEnv *, jclass, jint) {
    return nullptr;
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeProbeBytes(
        JNIEnv *, jclass, jbyteArray, jint) {
    return nullptr;
}
extern "C" JNIEXPORT jobject JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeDecodeSampledFd(
        JNIEnv *, jclass, jint, jint, jint, jboolean) {
    return nullptr;
}
extern "C" JNIEXPORT jobject JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeDecodeSampledBytes(
        JNIEnv *, jclass, jbyteArray, jint, jint, jboolean) {
    return nullptr;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeStreamTilesFd(
        JNIEnv *, jclass, jint, jint, jint, jobject) {
    return JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeJxlDecoder_nativeStreamTilesBytes(
        JNIEnv *, jclass, jbyteArray, jint, jint, jobject) {
    return JNI_FALSE;
}

#endif // HAVE_LIBJXL
