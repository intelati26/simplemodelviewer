// JNI bridge for the Android app (class io.github.intelati26.simplemodelview.NativeCore). Licensed under the GNU General Public License v3.
#include <jni.h>
#include <vector>
#include "spcrefs_core.h"

namespace {
    void throwRuntime(JNIEnv * env, const char * message) {
        jclass cls = env->FindClass("java/lang/RuntimeException");
        if (cls != nullptr) {
            env->ThrowNew(cls, message);
        }
    }
}

extern "C" {

JNIEXPORT jbyteArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_inflate(JNIEnv * env, jobject, jbyteArray raw) {
    const jsize size = env->GetArrayLength(raw);
    std::vector<uint8_t> in(static_cast<size_t>(size));
    env->GetByteArrayRegion(raw, 0, size, reinterpret_cast<jbyte *>(in.data()));
    char error[200] = {0};
    const long needed = spc_blosc_inflate(in.data(), in.size(), nullptr, 0, error, sizeof error);
    if (needed < 0) {
        throwRuntime(env, error);
        return nullptr;
    }
    std::vector<uint8_t> out(static_cast<size_t>(needed));
    if (spc_blosc_inflate(in.data(), in.size(), out.data(), out.size(), error, sizeof error) < 0) {
        throwRuntime(env, error);
        return nullptr;
    }
    jbyteArray result = env->NewByteArray(static_cast<jsize>(needed));
    env->SetByteArrayRegion(result, 0, static_cast<jsize>(needed), reinterpret_cast<const jbyte *>(out.data()));
    return result;
}

JNIEXPORT jfloatArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_decodeFloats(JNIEnv * env, jobject, jbyteArray raw, jstring dtype,
                                                                             jboolean compressed, jint count) {
    const jsize size = env->GetArrayLength(raw);
    std::vector<uint8_t> in(static_cast<size_t>(size));
    env->GetByteArrayRegion(raw, 0, size, reinterpret_cast<jbyte *>(in.data()));
    const char * type = env->GetStringUTFChars(dtype, nullptr);
    std::vector<float> out(static_cast<size_t>(count));
    char error[200] = {0};
    const int rc = spc_decode_chunk(in.data(), in.size(), type, compressed ? 1 : 0, out.data(), out.size(), error, sizeof error);
    env->ReleaseStringUTFChars(dtype, type);
    if (rc != 0) {
        throwRuntime(env, error);
        return nullptr;
    }
    jfloatArray result = env->NewFloatArray(count);
    if (result != nullptr) env->SetFloatArrayRegion(result, 0, count, out.data());   // null: the OutOfMemoryError is pending and reaches the caller
    return result;
}

JNIEXPORT jfloatArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_decodeMrmsNative(
    JNIEnv * env, jobject, jbyteArray file, jdouble west, jdouble south, jdouble east, jdouble north, jint step, jint pool, jdouble missing, jdouble despeckle,
    jdoubleArray info) {
    const jsize size = env->GetArrayLength(file);
    std::vector<uint8_t> in(static_cast<size_t>(size));
    env->GetByteArrayRegion(file, 0, size, reinterpret_cast<jbyte *>(in.data()));
    const bool speckle = despeckle == despeckle;      // NaN: off
    const spc_mrms_request request{west, south, east, north, step, pool, missing, speckle ? 5 : 0, speckle ? despeckle : 0.0};
    spc_mrms_result result{};
    float * values = nullptr;
    char error[200] = {0};
    if (spc_mrms_decode(in.data(), in.size(), &request, &values, &result, error, sizeof error) != 0) {
        throwRuntime(env, error);
        return nullptr;
    }
    const jsize count = result.columns * result.rows;
    jfloatArray out = env->NewFloatArray(count);
    if (out != nullptr) env->SetFloatArrayRegion(out, 0, count, values);
    spc_free(values);
    const double v[5] = {static_cast<double>(result.grid), static_cast<double>(result.columns), static_cast<double>(result.rows),
                         static_cast<double>(result.valid_time), result.source_d_lon};
    env->SetDoubleArrayRegion(info, 0, 5, v);
    return out;
}

JNIEXPORT jfloatArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_decodeGeotiffNative(JNIEnv * env, jobject, jbyteArray file, jintArray info) {
    const jsize size = env->GetArrayLength(file);
    std::vector<uint8_t> in(static_cast<size_t>(size));
    env->GetByteArrayRegion(file, 0, size, reinterpret_cast<jbyte *>(in.data()));
    spc_geotiff_result result{};
    float * values = nullptr;
    char error[200] = {0};
    if (spc_geotiff_decode(in.data(), in.size(), &values, &result, error, sizeof error) != 0) {
        throwRuntime(env, error);
        return nullptr;
    }
    const jsize count = result.columns * result.rows;
    jfloatArray out = env->NewFloatArray(count);
    if (out != nullptr) env->SetFloatArrayRegion(out, 0, count, values);
    spc_free(values);
    const jint v[3] = {result.grid, result.columns, result.rows};
    env->SetIntArrayRegion(info, 0, 3, v);
    return out;
}

JNIEXPORT jfloatArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_decodeGribNative(JNIEnv * env, jobject, jbyteArray file, jintArray info) {
    const jsize size = env->GetArrayLength(file);
    std::vector<uint8_t> in(static_cast<size_t>(size));
    env->GetByteArrayRegion(file, 0, size, reinterpret_cast<jbyte *>(in.data()));
    spc_grib_result result{};
    float * values = nullptr;
    char error[200] = {0};
    if (spc_grib_decode(in.data(), in.size(), &values, &result, error, sizeof error) != 0) {
        throwRuntime(env, error);
        return nullptr;
    }
    const jsize count = result.columns * result.rows;
    jfloatArray out = env->NewFloatArray(count);
    if (out != nullptr) env->SetFloatArrayRegion(out, 0, count, values);
    spc_free(values);
    const jint v[7] = {result.grid, result.columns, result.rows, result.category, result.number, result.level_type, result.level_value};
    env->SetIntArrayRegion(info, 0, 7, v);
    return out;
}

JNIEXPORT jfloatArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_decodeGribPrefixNative(JNIEnv * env, jobject, jbyteArray file, jintArray info) {
    const jsize size = env->GetArrayLength(file);
    std::vector<uint8_t> in(static_cast<size_t>(size));
    env->GetByteArrayRegion(file, 0, size, reinterpret_cast<jbyte *>(in.data()));
    spc_grib_result result{};
    float * values = nullptr;
    char error[200] = {0};
    if (spc_grib_decode_prefix(in.data(), in.size(), &values, &result, error, sizeof error) != 0) {
        throwRuntime(env, error);
        return nullptr;
    }
    const jsize count = result.columns * result.rows;
    jfloatArray out = env->NewFloatArray(count);
    if (out != nullptr) env->SetFloatArrayRegion(out, 0, count, values);
    spc_free(values);
    const jint v[8] = {result.grid, result.columns, result.rows, result.category, result.number, result.level_type, result.level_value, static_cast<jint>(result.values_decoded)};
    env->SetIntArrayRegion(info, 0, 8, v);
    return out;
}

JNIEXPORT jfloatArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_gridLongitudesNative(JNIEnv * env, jobject, jint grid, jint count) {
    std::vector<float> lon(static_cast<size_t>(count));
    spc_grid_longitudes(grid, lon.data());
    jfloatArray out = env->NewFloatArray(count);
    if (out != nullptr) env->SetFloatArrayRegion(out, 0, count, lon.data());
    return out;
}

JNIEXPORT jint JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_defineLatLonGridNative(
    JNIEnv *, jobject, jint columns, jint rows, jdouble southLat, jdouble westLon, jdouble dLat, jdouble dLon) {
    return spc_define_latlon_grid(columns, rows, southLat, westLon, dLat, dLon);
}

JNIEXPORT jintArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_planLambertBoxNative(
    JNIEnv * env, jobject, jdouble west, jdouble south, jdouble east, jdouble north, jdouble cell) {
    int columns = 0, rows = 0;
    const int id = spc_plan_lambert_box(west, south, east, north, cell, &columns, &rows);
    const jint v[3] = {id, columns, rows};
    jintArray result = env->NewIntArray(3);
    env->SetIntArrayRegion(result, 0, 3, v);
    return result;
}

JNIEXPORT jintArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_planLambertCropNative(
    JNIEnv * env, jobject, jint base, jdouble colMin, jdouble rowMin, jdouble colMax, jdouble rowMax, jdouble cell) {
    int columns = 0, rows = 0;
    const int id = spc_plan_lambert_crop(base, colMin, rowMin, colMax, rowMax, cell, &columns, &rows);
    const jint v[3] = {id, columns, rows};
    jintArray result = env->NewIntArray(3);
    env->SetIntArrayRegion(result, 0, 3, v);
    return result;
}

JNIEXPORT jfloatArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_reprojectNative(
    JNIEnv * env, jobject, jfloatArray values, jint srcGrid, jint dstGrid, jint dstCount) {
    const jsize n = env->GetArrayLength(values);
    std::vector<float> in(static_cast<size_t>(n));
    env->GetFloatArrayRegion(values, 0, n, in.data());
    std::vector<float> out(static_cast<size_t>(dstCount));
    spc_reproject(in.data(), srcGrid, dstGrid, out.data());
    jfloatArray result = env->NewFloatArray(dstCount);
    if (result != nullptr) env->SetFloatArrayRegion(result, 0, dstCount, out.data());   // null: the OutOfMemoryError is pending and reaches the caller
    return result;
}

JNIEXPORT jdoubleArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_latLonToGridNative(JNIEnv * env, jobject, jint grid, jdouble lat, jdouble lon) {
    double c = 0, r = 0;
    spc_latlon_to_grid(grid, lat, lon, &c, &r);
    const double v[2] = {c, r};
    jdoubleArray result = env->NewDoubleArray(2);
    env->SetDoubleArrayRegion(result, 0, 2, v);
    return result;
}

JNIEXPORT jdoubleArray JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_gridToLatLonNative(JNIEnv * env, jobject, jint grid, jdouble column, jdouble row) {
    double lat = 0, lon = 0;
    spc_grid_to_latlon(grid, column, row, &lat, &lon);
    const double v[2] = {lat, lon};
    jdoubleArray result = env->NewDoubleArray(2);
    env->SetDoubleArrayRegion(result, 0, 2, v);
    return result;
}

JNIEXPORT void JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_renderGlobe(JNIEnv * env, jobject, jint grid, jfloatArray values, jint width, jint height,
                                                                   jdouble radius, jdouble centerLat, jdouble centerLon, jint stride,
                                                                   jint domainArgb, jint kind, jdoubleArray stopValues, jintArray stopRgb,
                                                                   jdouble factor, jdouble offset, jdouble hideBelow, jdouble hideAbove, jdouble opacity, jintArray memberRgb,
                                                                   jintArray argb) {
    if (env->GetArrayLength(values) < spc_grid_columns(grid) * spc_grid_rows(grid) || env->GetArrayLength(argb) < width * height) {
        throwRuntime(env, "globe buffers are too small");
        return;
    }
    jfloat * v = env->GetFloatArrayElements(values, nullptr);
    const jsize stopCount = env->GetArrayLength(stopValues);
    jdouble * sv = env->GetDoubleArrayElements(stopValues, nullptr);
    jint * sc = env->GetIntArrayElements(stopRgb, nullptr);
    std::vector<spc_stop> stops(static_cast<size_t>(stopCount));
    for (jsize i = 0; i < stopCount; i += 1) {
        stops[static_cast<size_t>(i)] = {sv[i], static_cast<uint8_t>(sc[i] >> 16), static_cast<uint8_t>(sc[i] >> 8), static_cast<uint8_t>(sc[i])};
    }
    const jsize memberCount = env->GetArrayLength(memberRgb);
    jint * mr = env->GetIntArrayElements(memberRgb, nullptr);
    std::vector<uint32_t> members(static_cast<size_t>(memberCount));
    for (jsize i = 0; i < memberCount; i += 1) {
        members[static_cast<size_t>(i)] = static_cast<uint32_t>(mr[i]);
    }
    const spc_globe globe{grid, width, height, radius, centerLat, centerLon, stride, static_cast<uint32_t>(domainArgb)};
    const spc_style style{kind, stops.data(), static_cast<int>(stops.size()), factor, offset, hideBelow, members.data(), static_cast<int>(members.size()), hideAbove, opacity};
    jint * out = env->GetIntArrayElements(argb, nullptr);
    spc_render_globe(v, &globe, &style, reinterpret_cast<uint32_t *>(out));
    env->ReleaseIntArrayElements(argb, out, 0);
    env->ReleaseIntArrayElements(memberRgb, mr, JNI_ABORT);
    env->ReleaseIntArrayElements(stopRgb, sc, JNI_ABORT);
    env->ReleaseDoubleArrayElements(stopValues, sv, JNI_ABORT);
    env->ReleaseFloatArrayElements(values, v, JNI_ABORT);
}

JNIEXPORT void JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_renderPolar(JNIEnv * env, jobject, jint grid, jfloatArray values, jint width, jint height,
                                                                   jdouble radius, jdouble centerLon, jdouble edgeLat, jint north, jint stride,
                                                                   jint domainArgb, jint kind, jdoubleArray stopValues, jintArray stopRgb,
                                                                   jdouble factor, jdouble offset, jdouble hideBelow, jdouble hideAbove, jdouble opacity, jintArray memberRgb,
                                                                   jintArray argb) {
    if (env->GetArrayLength(values) < spc_grid_columns(grid) * spc_grid_rows(grid) || env->GetArrayLength(argb) < width * height) {
        throwRuntime(env, "polar buffers are too small");
        return;
    }
    jfloat * v = env->GetFloatArrayElements(values, nullptr);
    const jsize stopCount = env->GetArrayLength(stopValues);
    jdouble * sv = env->GetDoubleArrayElements(stopValues, nullptr);
    jint * sc = env->GetIntArrayElements(stopRgb, nullptr);
    std::vector<spc_stop> stops(static_cast<size_t>(stopCount));
    for (jsize i = 0; i < stopCount; i += 1) {
        stops[static_cast<size_t>(i)] = {sv[i], static_cast<uint8_t>(sc[i] >> 16), static_cast<uint8_t>(sc[i] >> 8), static_cast<uint8_t>(sc[i])};
    }
    const jsize memberCount = env->GetArrayLength(memberRgb);
    jint * mr = env->GetIntArrayElements(memberRgb, nullptr);
    std::vector<uint32_t> members(static_cast<size_t>(memberCount));
    for (jsize i = 0; i < memberCount; i += 1) {
        members[static_cast<size_t>(i)] = static_cast<uint32_t>(mr[i]);
    }
    const spc_polar polar{grid, width, height, radius, centerLon, edgeLat, north, stride, static_cast<uint32_t>(domainArgb)};
    const spc_style style{kind, stops.data(), static_cast<int>(stops.size()), factor, offset, hideBelow, members.data(), static_cast<int>(members.size()), hideAbove, opacity};
    jint * out = env->GetIntArrayElements(argb, nullptr);
    spc_render_polar(v, &polar, &style, reinterpret_cast<uint32_t *>(out));
    env->ReleaseIntArrayElements(argb, out, 0);
    env->ReleaseIntArrayElements(memberRgb, mr, JNI_ABORT);
    env->ReleaseIntArrayElements(stopRgb, sc, JNI_ABORT);
    env->ReleaseDoubleArrayElements(stopValues, sv, JNI_ABORT);
    env->ReleaseFloatArrayElements(values, v, JNI_ABORT);
}

JNIEXPORT void JNICALL Java_io_github_intelati26_simplemodelview_NativeCore_render(JNIEnv * env, jobject, jint grid, jfloatArray values, jint col0, jint row0, jint cols,
                                                              jint rows, jint scale, jint step, jint kind, jdoubleArray stopValues, jintArray stopRgb,
                                                              jdouble factor, jdouble offset, jdouble hideBelow, jdouble hideAbove, jdouble opacity, jintArray memberRgb,
                                                              jintArray argb) {
    const jsize n = env->GetArrayLength(values);
    if (n < spc_grid_columns(grid) * spc_grid_rows(grid) || env->GetArrayLength(argb) < (cols * scale / (step > 1 ? step : 1)) * (rows * scale / (step > 1 ? step : 1))) {
        throwRuntime(env, "render buffers are too small");
        return;
    }
    jfloat * v = env->GetFloatArrayElements(values, nullptr);
    const jsize stopCount = env->GetArrayLength(stopValues);
    jdouble * sv = env->GetDoubleArrayElements(stopValues, nullptr);
    jint * sc = env->GetIntArrayElements(stopRgb, nullptr);
    std::vector<spc_stop> stops(static_cast<size_t>(stopCount));
    for (jsize i = 0; i < stopCount; i += 1) {
        stops[static_cast<size_t>(i)] = {sv[i], static_cast<uint8_t>(sc[i] >> 16), static_cast<uint8_t>(sc[i] >> 8), static_cast<uint8_t>(sc[i])};
    }
    const jsize memberCount = env->GetArrayLength(memberRgb);
    jint * mr = env->GetIntArrayElements(memberRgb, nullptr);
    std::vector<uint32_t> members(static_cast<size_t>(memberCount));
    for (jsize i = 0; i < memberCount; i += 1) {
        members[static_cast<size_t>(i)] = static_cast<uint32_t>(mr[i]);
    }
    const spc_view view{grid, col0, row0, cols, rows, scale, step};
    const spc_style style{kind, stops.data(), static_cast<int>(stops.size()), factor, offset, hideBelow, members.data(), static_cast<int>(members.size()), hideAbove, opacity};
    jint * out = env->GetIntArrayElements(argb, nullptr);
    spc_render(v, &view, &style, reinterpret_cast<uint32_t *>(out));
    env->ReleaseIntArrayElements(argb, out, 0);
    env->ReleaseIntArrayElements(memberRgb, mr, JNI_ABORT);
    env->ReleaseIntArrayElements(stopRgb, sc, JNI_ABORT);
    env->ReleaseDoubleArrayElements(stopValues, sv, JNI_ABORT);
    env->ReleaseFloatArrayElements(values, v, JNI_ABORT);
}

}
