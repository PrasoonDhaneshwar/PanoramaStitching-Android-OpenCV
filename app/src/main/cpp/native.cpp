#include "flat.h"

#include <android/log.h>
#include <jni.h>
#include <opencv2/imgcodecs.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/stitching.hpp>

#include <algorithm>
#include <string>

using namespace cv;

namespace {

const int FLAT = 1;

std::string text(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

int stitchPanorama(const std::vector<Mat> &images, Mat &result, bool crop) {
    Ptr<Stitcher> stitcher = Stitcher::create(Stitcher::PANORAMA);
    // the default of 1.0 silently dropped half of a real handheld set
    stitcher->setPanoConfidenceThresh(0.6);
    Mat pano;
    if (stitcher->stitch(images, pano) != Stitcher::OK) return 0;
    const Rect inner = crop ? largestInnerRect(stitcher->resultMask().getMat(ACCESS_READ)) : Rect();
    result = inner.area() > 0 ? pano(inner).clone() : pano;
    return (int) stitcher->component().size();
}

} // namespace

// Returns the number of photos used, 0 if they could not be joined, -1 on an error
extern "C" JNIEXPORT jint JNICALL
Java_com_prasoon_panoramastitching_NativePanorama_stitch(JNIEnv *env, jclass, jobjectArray paths,
                                                         jstring outputPath, jint mode, jboolean crop) {
    try {
        std::vector<Mat> images;
        const jsize count = env->GetArrayLength(paths);
        for (jsize i = 0; i < count; i++) {
            auto path = (jstring) env->GetObjectArrayElement(paths, i);
            Mat image = imread(text(env, path), IMREAD_COLOR); // applies the EXIF rotation
            env->DeleteLocalRef(path);
            if (image.empty()) return -1;
            const double scale = mode == FLAT ? std::min(1.0, 2000.0 / std::max(image.cols, image.rows))
                                              : std::min(1.0, 1000.0 / image.rows);
            if (scale < 1) resize(image, image, Size(), scale, scale, INTER_AREA);
            images.push_back(image);
        }
        if (images.size() < 2) return 0;

        Mat result;
        const int used = mode == FLAT ? stitchFlat(images, result, crop) : stitchPanorama(images, result, crop);
        if (used < 2) return 0;
        return imwrite(text(env, outputPath), result, {IMWRITE_JPEG_QUALITY, 92}) ? used : -1;
    } catch (const std::exception &e) { // includes cv::Exception and std::bad_alloc
        __android_log_print(ANDROID_LOG_ERROR, "Panorama", "Stitching failed: %s", e.what());
        return -1;
    }
}
