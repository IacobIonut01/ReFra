/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 *
 * JNI bridge exposing libheif's memory-bounded tiled decode to Kotlin. Enables crisp zoom of very
 * large (e.g. 100MP) HEIC/HEIF images without decoding the whole frame: only the requested grid
 * tiles are decoded, each at native resolution.
 *
 * When HAVE_LIBHEIF is not defined (an ABI without prebuilt libs), the functions are compiled as
 * stubs that report "unavailable" so the Kotlin layer transparently falls back to its non-native
 * region-decode path.
 */

#include <jni.h>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <utility>
#include <vector>

#ifdef HAVE_LIBHEIF

#include <android/log.h>
#include <libheif/heif.h>
#include <libheif/heif_properties.h>

#define LOG_TAG "HeifTilesJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

    // A rotation or mirror in file order. Clap is not recorded: the offsets already cover it.
    struct TransformOp {
        bool rotation;  // true: value is ccw degrees; false: value is a heif_transform_mirror_direction
        int value;
    };

// Displayed geometry of a grid image: size after rotation/mirror/clap, the grid, and how far the
// first tile starts left of and above the displayed image (the grid padding plus any clap crop).
    struct DisplayGeometry {
        int64_t width = 0, height = 0;
        int64_t tileWidth = 0, tileHeight = 0;
        int64_t columns = 0, rows = 0;
        int64_t left = 0, top = 0;
        // Untransformed grid, and the ops that map raw tiles and pixels to displayed ones.
        int64_t rawColumns = 0, rawRows = 0;
        std::vector<TransformOp> ops;
    };

    struct Dims {
        int64_t w, h;
    };

// Holds an open libheif context + primary handle + displayed geometry for one image.
    struct HeifTiler {
        heif_context *ctx = nullptr;
        heif_image_handle *handle = nullptr;
        DisplayGeometry geometry{};
        // libheif reads without copying, so the source bytes must outlive the context.
        uint8_t *data = nullptr;
        size_t dataSize = 0;
    };

// libheif's transformed tiling (process_image_transformations) gets the grid padding wrong for
// rotated and clap'd images, and it does not apply clap to tiles at all. So the geometry is
// rebuilt here from the untransformed tiling, following the transform chain in file order.
// nativeDecodeTile maps displayed tiles back to raw tiles itself, so libheif's tile transforms are not used.
    bool computeDisplayGeometry(heif_context *ctx, heif_image_handle *handle, DisplayGeometry &out) {
        heif_image_tiling raw{};
        if (heif_image_handle_get_image_tiling(handle, 0, &raw).code != heif_error_Ok) return false;
        if (raw.tile_width == 0 || raw.tile_height == 0 || raw.num_columns == 0 || raw.num_rows == 0) {
            return false;
        }
        int64_t w = raw.image_width;
        int64_t h = raw.image_height;
        int64_t tw = raw.tile_width;
        int64_t th = raw.tile_height;
        int64_t cols = raw.num_columns;
        int64_t rows = raw.num_rows;
        // Padding on each side of the image inside the grid.
        int64_t L = 0;
        int64_t T = 0;
        int64_t R = cols * tw - w;
        int64_t B = rows * th - h;
        if (R < 0 || B < 0) return false;
        std::vector<TransformOp> ops;

        const heif_item_id id = heif_image_handle_get_item_id(handle);
        const int count = heif_item_get_transformation_properties(ctx, id, nullptr, 0);
        std::vector<heif_property_id> props(count > 0 ? static_cast<size_t>(count) : 0);
        if (count > 0) heif_item_get_transformation_properties(ctx, id, props.data(), count);

        for (heif_property_id prop : props) {
            switch (heif_item_get_property_type(ctx, id, prop)) {
                case heif_item_property_type_transform_rotation: {
                    const int ccw = heif_item_get_property_transform_rotation_ccw(ctx, id, prop);
                    if (ccw == 90 || ccw == 180 || ccw == 270) ops.push_back(TransformOp{true, ccw});
                    if (ccw == 90 || ccw == 270) {
                        const int64_t nL = ccw == 90 ? T : B;
                        const int64_t nT = ccw == 90 ? R : L;
                        const int64_t nR = ccw == 90 ? B : T;
                        const int64_t nB = ccw == 90 ? L : R;
                        L = nL; T = nT; R = nR; B = nB;
                        std::swap(w, h);
                        std::swap(tw, th);
                        std::swap(cols, rows);
                    } else if (ccw == 180) {
                        std::swap(L, R);
                        std::swap(T, B);
                    }
                    break;
                }
                case heif_item_property_type_transform_mirror: {
                    const heif_transform_mirror_direction dir =
                            heif_item_get_property_transform_mirror(ctx, id, prop);
                    if (dir == heif_transform_mirror_direction_horizontal ||
                        dir == heif_transform_mirror_direction_vertical) {
                        ops.push_back(TransformOp{false, static_cast<int>(dir)});
                    }
                    if (dir == heif_transform_mirror_direction_horizontal) {
                        std::swap(L, R);
                    } else if (dir == heif_transform_mirror_direction_vertical) {
                        std::swap(T, B);
                    }
                    break;
                }
                case heif_item_property_type_transform_crop: {
                    int cl = 0, ct = 0, cr = 0, cb = 0;
                    heif_item_get_property_transform_crop_borders(
                            ctx, id, prop, static_cast<int>(w), static_cast<int>(h), &cl, &ct, &cr, &cb);
                    cl = cl < 0 ? 0 : cl;
                    ct = ct < 0 ? 0 : ct;
                    cr = cr < 0 ? 0 : cr;
                    cb = cb < 0 ? 0 : cb;
                    if (cl + cr >= w || ct + cb >= h) return false;
                    L += cl; R += cr; T += ct; B += cb;
                    w -= cl + cr;
                    h -= ct + cb;
                    break;
                }
                default:
                    break;
            }
        }
        out.width = w;
        out.height = h;
        out.tileWidth = tw;
        out.tileHeight = th;
        out.columns = cols;
        out.rows = rows;
        out.left = L;
        out.top = T;
        out.rawColumns = raw.num_columns;
        out.rawRows = raw.num_rows;
        out.ops = std::move(ops);
        return true;
    }

// Dimensions entering each op, given the dimensions entering the whole chain.
    std::vector<Dims> opInputDims(const std::vector<TransformOp> &ops, Dims start) {
        std::vector<Dims> dims;
        dims.reserve(ops.size());
        Dims d = start;
        for (const TransformOp &op : ops) {
            dims.push_back(d);
            if (op.rotation && (op.value == 90 || op.value == 270)) d = Dims{d.h, d.w};
        }
        return dims;
    }

    Dims chainOutputDims(const std::vector<TransformOp> &ops, Dims start) {
        Dims d = start;
        for (const TransformOp &op : ops) {
            if (op.rotation && (op.value == 90 || op.value == 270)) d = Dims{d.h, d.w};
        }
        return d;
    }

// Maps a position in one op's output back to its input, given that op's input dimensions.
    void inverseOp(const TransformOp &op, Dims in, int64_t &x, int64_t &y) {
        if (op.rotation) {
            if (op.value == 90) {
                const int64_t nx = in.w - 1 - y;
                y = x;
                x = nx;
            } else if (op.value == 270) {
                const int64_t nx = y;
                y = in.h - 1 - x;
                x = nx;
            } else {
                x = in.w - 1 - x;
                y = in.h - 1 - y;
            }
        } else if (op.value == heif_transform_mirror_direction_horizontal) {
            x = in.w - 1 - x;
        } else {
            y = in.h - 1 - y;
        }
    }

    jint packArgb(const uint8_t *rgba) {
        return (static_cast<jint>(rgba[3]) << 24) | (static_cast<jint>(rgba[0]) << 16) |
               (static_cast<jint>(rgba[1]) << 8) | static_cast<jint>(rgba[2]);
    }

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeSelfTest(JNIEnv *, jclass) {
    return JNI_TRUE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeOpen(JNIEnv *env, jclass, jbyteArray data) {
    if (data == nullptr) return 0;
    const jsize size = env->GetArrayLength(data);
    if (size <= 0) return 0;

    auto *tiler = new HeifTiler();
    tiler->dataSize = static_cast<size_t>(size);
    tiler->data = static_cast<uint8_t *>(malloc(tiler->dataSize));
    if (tiler->data == nullptr) {
        delete tiler;
        return 0;
    }
    env->GetByteArrayRegion(data, 0, size, reinterpret_cast<jbyte *>(tiler->data));

    tiler->ctx = heif_context_alloc();
    heif_error err = heif_context_read_from_memory_without_copy(
            tiler->ctx, tiler->data, tiler->dataSize, nullptr);
    if (err.code != heif_error_Ok) {
        LOGE("read_from_memory failed: %s", err.message);
        heif_context_free(tiler->ctx);
        free(tiler->data);
        delete tiler;
        return 0;
    }

    err = heif_context_get_primary_image_handle(tiler->ctx, &tiler->handle);
    if (err.code != heif_error_Ok || tiler->handle == nullptr) {
        LOGE("get_primary_image_handle failed: %s", err.message);
        heif_context_free(tiler->ctx);
        free(tiler->data);
        delete tiler;
        return 0;
    }

    if (!computeDisplayGeometry(tiler->ctx, tiler->handle, tiler->geometry)) {
        LOGE("display geometry failed");
        heif_image_handle_release(tiler->handle);
        heif_context_free(tiler->ctx);
        free(tiler->data);
        delete tiler;
        return 0;
    }

    return reinterpret_cast<jlong>(tiler);
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeGetInfo(JNIEnv *env, jclass, jlong ptr) {
    auto *tiler = reinterpret_cast<HeifTiler *>(ptr);
    if (tiler == nullptr) return nullptr;
    int lumaBits = heif_image_handle_get_luma_bits_per_pixel(tiler->handle);
    if (lumaBits <= 0) lumaBits = 8;
    const DisplayGeometry &g = tiler->geometry;
    jint info[9] = {
            static_cast<jint>(g.width),
            static_cast<jint>(g.height),
            static_cast<jint>(g.tileWidth),
            static_cast<jint>(g.tileHeight),
            static_cast<jint>(g.columns),
            static_cast<jint>(g.rows),
            static_cast<jint>(lumaBits),
            static_cast<jint>(g.left),
            static_cast<jint>(g.top),
    };
    jintArray out = env->NewIntArray(9);
    if (out == nullptr) return nullptr;
    env->SetIntArrayRegion(out, 0, 9, info);
    return out;
}

// Returns an int[] laid out as [width, height, pixels...] where pixels are packed ARGB_8888,
// or null on failure. Decodes exactly one grid tile at native resolution (bounded memory).
extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeDecodeTile(
        JNIEnv *env, jclass, jlong ptr, jint tileX, jint tileY) {
    auto *tiler = reinterpret_cast<HeifTiler *>(ptr);
    if (tiler == nullptr) return nullptr;
    const DisplayGeometry &g = tiler->geometry;
    if (tileX < 0 || tileY < 0 || tileX >= g.columns || tileY >= g.rows) return nullptr;

    // Map the displayed tile to its raw grid cell by undoing the ops, last first.
    const std::vector<Dims> gridDims = opInputDims(g.ops, Dims{g.rawColumns, g.rawRows});
    int64_t tx = tileX;
    int64_t ty = tileY;
    for (size_t i = g.ops.size(); i-- > 0;) inverseOp(g.ops[i], gridDims[i], tx, ty);
    if (tx < 0 || ty < 0 || tx >= g.rawColumns || ty >= g.rawRows) return nullptr;

    heif_decoding_options *options = heif_decoding_options_alloc();
    if (options != nullptr) {
        options->ignore_transformations = 1;
    }

    heif_image *img = nullptr;
    heif_error err = heif_image_handle_decode_image_tile(
            tiler->handle, &img,
            heif_colorspace_RGB, heif_chroma_interleaved_RGBA,
            options,
            static_cast<uint32_t>(tx), static_cast<uint32_t>(ty));
    if (options != nullptr) heif_decoding_options_free(options);

    if (err.code != heif_error_Ok || img == nullptr) {
        LOGE("decode_image_tile(%d,%d) failed: %s", tileX, tileY, err.message);
        return nullptr;
    }

    const int w = heif_image_get_width(img, heif_channel_interleaved);
    const int h = heif_image_get_height(img, heif_channel_interleaved);
    if (w <= 0 || h <= 0) {
        heif_image_release(img);
        return nullptr;
    }

    int stride = 0;
    const uint8_t *plane = heif_image_get_plane_readonly(img, heif_channel_interleaved, &stride);
    if (plane == nullptr) {
        heif_image_release(img);
        return nullptr;
    }

    const Dims outDims = chainOutputDims(g.ops, Dims{w, h});
    const jsize total = static_cast<jsize>(outDims.w) * static_cast<jsize>(outDims.h) + 2;
    jintArray out = env->NewIntArray(total);
    if (out == nullptr) {
        heif_image_release(img);
        return nullptr;
    }

    jint *buf = env->GetIntArrayElements(out, nullptr);
    if (buf == nullptr) {
        heif_image_release(img);
        return nullptr;
    }
    buf[0] = static_cast<jint>(outDims.w);
    buf[1] = static_cast<jint>(outDims.h);
    jint *dst = buf + 2;
    if (g.ops.empty()) {
        // Repack interleaved RGBA (byte order R,G,B,A) into packed ARGB_8888 ints.
        for (int y = 0; y < h; ++y) {
            const uint8_t *row = plane + static_cast<size_t>(y) * stride;
            for (int x = 0; x < w; ++x) {
                dst[y * w + x] = packArgb(row + x * 4);
            }
        }
    } else {
        // Each output pixel is read from the raw tile through the reversed ops.
        const std::vector<Dims> pixelDims = opInputDims(g.ops, Dims{w, h});
        for (int64_t oy = 0; oy < outDims.h; ++oy) {
            for (int64_t ox = 0; ox < outDims.w; ++ox) {
                int64_t x = ox;
                int64_t y = oy;
                for (size_t i = g.ops.size(); i-- > 0;) inverseOp(g.ops[i], pixelDims[i], x, y);
                const uint8_t *row = plane + static_cast<size_t>(y) * stride;
                dst[oy * outDims.w + ox] = packArgb(row + x * 4);
            }
        }
    }
    env->ReleaseIntArrayElements(out, buf, 0);
    heif_image_release(img);
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeClose(JNIEnv *, jclass, jlong ptr) {
    auto *tiler = reinterpret_cast<HeifTiler *>(ptr);
    if (tiler == nullptr) return;
    if (tiler->handle != nullptr) heif_image_handle_release(tiler->handle);
    if (tiler->ctx != nullptr) heif_context_free(tiler->ctx);
    if (tiler->data != nullptr) free(tiler->data);
    delete tiler;
}

#else // !HAVE_LIBHEIF — stubs so the .so still loads and the Kotlin layer falls back.

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeSelfTest(JNIEnv*, jclass) {
    return JNI_FALSE;
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeOpen(JNIEnv*, jclass, jbyteArray) {
    return 0;
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeGetInfo(JNIEnv*, jclass, jlong) {
    return nullptr;
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeDecodeTile(JNIEnv*, jclass, jlong, jint, jint) {
    return nullptr;
}
extern "C" JNIEXPORT void JNICALL
Java_com_dot_gallery_core_decoder_NativeHeifTiler_nativeClose(JNIEnv*, jclass, jlong) {
}

#endif // HAVE_LIBHEIF
