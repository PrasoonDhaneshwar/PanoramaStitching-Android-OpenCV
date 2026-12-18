#include "flat.h"

#include <android/log.h>
#include <jni.h>
#include <opencv2/features2d.hpp>
#include <opencv2/imgcodecs.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/stitching.hpp>

#include <algorithm>
#include <cmath>
#include <atomic>
#include <string>
#include <vector>

using namespace cv;

namespace {

const int FLAT = 1;
const double TILT_FOR_SPHERE = 40; // degrees
const double PANORAMA_ROWS[] = {1000, 1600, 2200}; // by detail level
const double FLAT_PIXELS[] = {0, 12e6, 36e6};       // size of the Flat result, 0 = as worked on
std::atomic<int> progress{0};

std::string text(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

// How the photos were placed at the careful size. The larger Panorama is composed with the same
// placement: registering again on larger copies came out differently, with ghosts and bent lines.
struct Placement {
    std::vector<detail::CameraParams> cameras;
    std::vector<int> component;
};
Placement placed;

// How far the photos look up and down from each other, in degrees: the angle between the highest and the
// lowest optical axis above the horizon. The cameras are as the stitcher left them, upright by wave correction.
double tiltSpread(const std::vector<detail::CameraParams> &cameras) {
    double low = 90, high = -90;
    for (const detail::CameraParams &camera : cameras) {
        Mat rotation;
        camera.R.convertTo(rotation, CV_64F);
        // R takes the camera to the world, so its third column is where the camera looks, and the second element the height
        const double tilt = asin(std::max(-1.0, std::min(1.0, rotation.at<double>(1, 2)))) * 180 / CV_PI;
        low = std::min(low, tilt);
        high = std::max(high, tilt);
    }
    return high - low;
}

// from and span place the work on the progress bar. With {reuse} the photos are not registered but
// put where {reuse} says; with {keep} the placement found is kept for that.
int stitchPanorama(const std::vector<Mat> &images, Mat &result, bool crop, double from, double span, int tries,
                   Placement *keep = nullptr, const Placement *reuse = nullptr) {
    Ptr<Stitcher> stitcher = Stitcher::create(Stitcher::PANORAMA);
    // A cylinder around the upright keeps walls and pillars upright, where a sphere leans and bends them.
    // It is only used until the photos reach far up or down (see tiltSpread), where a sphere does better.
    stitcher->setWarper(makePtr<CylindricalWarper>());
    // each colour channel is levelled on its own, so that photos taken with the exposure free, and with
    // a little shift of colour, are brought to common ground
    stitcher->setExposureCompensator(makePtr<detail::BlocksChannelsCompensator>(32, 32, 1));
    // the default of 1.0 silently dropped half of a real handheld set
    stitcher->setPanoConfidenceThresh(0.6);
    // SIFT finds far more reliable matches than the default ORB: it joins photos ORB could not (a close corner,
    // 3 of 6 became 6 of 6) and lines up near objects, so that a poster in a close room is no longer torn
    stitcher->setFeaturesFinder(SIFT::create(0));
    Mat pano;
    if (reuse) {
        std::vector<Mat> used;
        for (int i : reuse->component) {
            if (i >= (int) images.size()) return 0;
            used.push_back(images[i]);
        }
        if (used.size() < 2) return 0;
        if (stitcher->setTransform(used, reuse->cameras) != Stitcher::OK) return 0;
    } else {
        // the two halves of stitch(), so that the bar can move in between
        // registration is partly chance: photos that do not join at first often do on another go
        for (int attempt = 1; stitcher->estimateTransform(images) != Stitcher::OK; attempt++) {
            if (attempt >= tries) return 0;
        }
        if (keep) {
            keep->cameras = stitcher->cameras();
            keep->component = stitcher->component();
        }
    }
    {
        const double spread = tiltSpread(stitcher->cameras());
        __android_log_print(ANDROID_LOG_INFO, "Panorama", "photos look up and down by %.0f degrees", spread);
        if (spread > TILT_FOR_SPHERE) stitcher->setWarper(makePtr<SphericalWarper>());
    }
    reportProgress(from + 0.6 * span);
    if (stitcher->composePanorama(pano) != Stitcher::OK) return 0;
    reportProgress(from + 0.95 * span);
    const Rect inner = crop ? largestInnerRect(stitcher->resultMask().getMat(ACCESS_READ)) : Rect();
    result = inner.area() > 0 ? pano(inner).clone() : pano;
    return (int) stitcher->component().size();
}

std::vector<Mat> load(const std::vector<std::string> &files, double longest, double rows, double from, double to) {
    std::vector<Mat> images;
    for (const std::string &file : files) {
        Mat image = imread(file, IMREAD_COLOR); // applies the EXIF rotation
        if (image.empty()) return {};
        double scale = 1;
        if (longest > 0) scale = std::min(1.0, longest / std::max(image.cols, image.rows));
        else scale = std::min(1.0, rows / image.rows);
        if (scale < 1) resize(image, image, Size(), scale, scale, INTER_AREA);
        images.push_back(image);
        reportProgress(from + (to - from) * images.size() / files.size());
    }
    return images;
}

} // namespace

void reportProgress(double percent) {
    const int value = (int) percent;
    int current = progress.load();
    while (value > current && !progress.compare_exchange_weak(current, value)) {
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_prasoon_panoramastitching_NativePanorama_progress(JNIEnv *, jclass) {
    return progress.load();
}

// Returns the number of photos used, 0 if they could not be joined, -1 on an error.
// detail 0, 1 or 2 says how much memory the phone can spare for a larger, sharper picture.
// A Panorama is done in one go (stage 0), or in two: the careful size first so that something can be
// shown (stage 1), then the larger sizes, which only count if they join as many photos as the
// {known} of the first (stage 2, returns 0 when nothing better came out).
extern "C" JNIEXPORT jint JNICALL
Java_com_prasoon_panoramastitching_NativePanorama_stitch(JNIEnv *env, jclass, jobjectArray paths,
                                                         jstring outputPath, jint mode, jboolean crop,
                                                         jint detail, jint tries, jint stage, jint known) {
    progress = 0;
    std::vector<std::string> files;
    const jsize count = env->GetArrayLength(paths);
    for (jsize i = 0; i < count; i++) {
        auto path = (jstring) env->GetObjectArrayElement(paths, i);
        files.push_back(text(env, path));
        env->DeleteLocalRef(path);
    }
    const std::string output = text(env, outputPath);
    const int wanted = std::max(0, std::min(2, (int) detail));

    try {
        if (mode == FLAT) {
            std::vector<Mat> images = load(files, 2000, 0, 0, 4);
            if (images.size() < 2) return images.empty() ? -1 : 0;
            Mat result;
            // a failure to build the larger picture is handled inside and keeps the smaller one
            const int used = stitchFlat(images, result, crop,
                                        [&](int i) { return imread(files[i], IMREAD_COLOR); }, FLAT_PIXELS[wanted]);
            if (used < 2) return 0;
            return imwrite(output, result, {IMWRITE_JPEG_QUALITY, 92}) ? used : -1;
        }

        // The panorama is first joined at the careful size. A larger try only replaces it if it
        // joins as many photos, since registration can turn out differently at another size. It can
        // also fail at the largest size and work one below, so the sizes are tried from the top.
        Mat best;
        int bestUsed = stage == 2 ? known : 0;
        std::vector<int> levels;
        if (stage != 2) levels.push_back(0);
        if (stage != 1) {
            for (int level = wanted; level > 0; level--) levels.push_back(level);
        }
        for (int level : levels) {
            const double share = wanted > 0 ? (stage == 2 ? 95.0 : 50.0) / wanted : 0;
            const double from = level == 0 ? 0 : (stage == 2 ? 0 : 45) + (wanted - level) * share;
            const double to = level == 0 ? (wanted > 0 && stage == 0 ? 45 : 95) : from + share;
            try {
                std::vector<Mat> images = load(files, 0, PANORAMA_ROWS[level], from, from + 0.15 * (to - from));
                if (images.size() < 2) return images.empty() ? -1 : 0;
                Mat result;
                // a larger size is not retried, there is a smaller one to fall back on
                const int used = stitchPanorama(images, result, crop, from + 0.15 * (to - from), 0.85 * (to - from),
                                                level == 0 ? tries : 1, stage == 1 ? &placed : nullptr,
                                                stage == 2 ? &placed : nullptr);
                __android_log_print(ANDROID_LOG_INFO, "Panorama", "panorama at detail %d: %d of %d photos, %d x %d",
                                    level, used, (int) images.size(), result.cols, result.rows);
                if (used > bestUsed || (used == bestUsed && used > 0 && level > 0)) {
                    best = result;
                    bestUsed = used;
                    if (level > 0) break;
                }
            } catch (const std::exception &e) {
                __android_log_print(ANDROID_LOG_ERROR, "Panorama", "Panorama at detail %d failed: %s", level, e.what());
                if (level == 0) throw;
            }
            // photos that do not join at the careful size are not worth a slower try at a larger one
            if (bestUsed < 2) break;
        }
        if (bestUsed < 2 || best.empty()) return 0;
        return imwrite(output, best, {IMWRITE_JPEG_QUALITY, 92}) ? bestUsed : -1;
    } catch (const std::exception &e) { // includes cv::Exception and std::bad_alloc
        __android_log_print(ANDROID_LOG_ERROR, "Panorama", "Stitching failed: %s", e.what());
        return -1;
    }
}
