// Live overlap guide: where the camera points now, relative to the photos already taken.
#include <android/log.h>
#include <jni.h>
#include <opencv2/calib3d.hpp>
#include <opencv2/features2d.hpp>
#include <opencv2/imgcodecs.hpp>
#include <opencv2/imgproc.hpp>

#include <algorithm>
#include <map>
#include <mutex>
#include <string>
#include <vector>

using namespace cv;

namespace {

const int WORK_WIDTH = 360;       // frames and photos are compared at this width
const int GRID_COLS = 6, GRID_ROWS = 8, PER_CELL = 20;
const int MIN_FEATURES = 40;      // a frame with fewer (blank wall, dark) cannot be judged
const int MIN_INLIERS = 12;      // matches that must agree on where the view is

struct Frame {
    Size size;
    std::vector<KeyPoint> points;
    Mat descriptors;
};

std::mutex lock;
std::map<int, Frame> references;

Frame describe(Mat gray) {
    if (gray.cols != WORK_WIDTH) {
        resize(gray, gray, Size(WORK_WIDTH, cvRound(gray.rows * (double) WORK_WIDTH / gray.cols)), 0, 0,
               INTER_AREA);
    }
    Frame frame;
    frame.size = gray.size();
    const Ptr<ORB> orb = ORB::create(6000, 1.2f, 6, 15, 0, 2, ORB::HARRIS_SCORE, 31, 7);
    std::vector<KeyPoint> all;
    orb->detect(gray, all);
    // The strongest few of every part of the picture: otherwise one busy object takes nearly all of
    // them and a view that overlaps somewhere else cannot be matched
    std::sort(all.begin(), all.end(),
              [](const KeyPoint &p, const KeyPoint &q) { return p.response > q.response; });
    int taken[GRID_ROWS][GRID_COLS] = {};
    for (const KeyPoint &p : all) {
        const int col = std::min(GRID_COLS - 1, (int) (p.pt.x * GRID_COLS / gray.cols));
        const int row = std::min(GRID_ROWS - 1, (int) (p.pt.y * GRID_ROWS / gray.rows));
        if (taken[row][col] < PER_CELL) {
            taken[row][col]++;
            frame.points.push_back(p);
        }
    }
    orb->compute(gray, frame.points, frame.descriptors);
    return frame;
}

// Offset of the live view's centre from the reference's centre, in reference widths and heights
bool locate(const Frame &live, const Frame &ref, double &dx, double &dy, int &inliers) {
    if (ref.descriptors.rows < MIN_INLIERS) return false;
    std::vector<std::vector<DMatch>> matches;
    BFMatcher(NORM_HAMMING).knnMatch(live.descriptors, ref.descriptors, matches, 2);
    std::vector<Point2f> from, to;
    for (const auto &m : matches) {
        if (m.size() == 2 && m[0].distance < 0.8f * m[1].distance) {
            from.push_back(live.points[m[0].queryIdx].pt);
            to.push_back(ref.points[m[0].trainIdx].pt);
        }
    }
    if ((int) from.size() < MIN_INLIERS) return false;
    // turning the camera maps one view onto the other by a homography, keystoning included
    Mat mask;
    const Mat H = findHomography(from, to, RANSAC, 4.0, mask);
    if (H.empty()) return false;
    inliers = countNonZero(mask);
    if (inliers < MIN_INLIERS) return false;
    const Matx33d m = H;
    const double cx = live.size.width / 2.0, cy = live.size.height / 2.0;
    const double w = m(2, 0) * cx + m(2, 1) * cy + m(2, 2);
    if (w < 0.2) return false;
    const double x = (m(0, 0) * cx + m(0, 1) * cy + m(0, 2)) / w;
    const double y = (m(1, 0) * cx + m(1, 1) * cy + m(1, 2)) / w;
    // near the centre, a plausible view is neither much larger nor much smaller, nor turned over
    const double a = (m(0, 0) - x * m(2, 0)) / w, b = (m(0, 1) - x * m(2, 1)) / w;
    const double c = (m(1, 0) - y * m(2, 0)) / w, d = (m(1, 1) - y * m(2, 1)) / w;
    const double area = a * d - b * c;
    if (area < 0.4 || area > 2.5 || a <= 0 || d <= 0) return false;
    dx = (x - ref.size.width / 2.0) / ref.size.width;
    dy = (y - ref.size.height / 2.0) / ref.size.height;
    return true;
}

} // namespace

// Remembers a taken photo (a JPEG file, EXIF rotation applied)
extern "C" JNIEXPORT jboolean JNICALL
Java_com_prasoon_panoramastitching_OverlapGuide_addReference(JNIEnv *env, jclass, jint id, jstring path) {
    try {
        const char *chars = env->GetStringUTFChars(path, nullptr);
        const std::string file = chars ? chars : "";
        // decoding at a quarter is much quicker, if that is still as wide as the comparison
        Mat gray = imread(file, IMREAD_REDUCED_GRAYSCALE_4);
        if (!gray.empty() && gray.cols < WORK_WIDTH) gray = imread(file, IMREAD_GRAYSCALE);
        if (chars) env->ReleaseStringUTFChars(path, chars);
        if (gray.empty()) return JNI_FALSE;
        Frame frame = describe(gray);
        std::lock_guard<std::mutex> guard(lock);
        references[id] = std::move(frame);
        return JNI_TRUE;
    } catch (const std::exception &e) {
        __android_log_print(ANDROID_LOG_ERROR, "Panorama", "Guide: %s", e.what());
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_prasoon_panoramastitching_OverlapGuide_removeReference(JNIEnv *, jclass, jint id) {
    std::lock_guard<std::mutex> guard(lock);
    references.erase(id);
}

extern "C" JNIEXPORT void JNICALL
Java_com_prasoon_panoramastitching_OverlapGuide_clear(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> guard(lock);
    references.clear();
}

// y: the luminance plane of a camera frame. rotation: clockwise degrees that make it upright.
// Returns [number of features, then id, dx, dy, inliers for every photo the frame matches].
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_prasoon_panoramastitching_OverlapGuide_match(JNIEnv *env, jclass, jobject y, jint width,
                                                      jint height, jint rowStride, jint rotation) {
    std::vector<float> out = {0};
    try {
        auto *data = (uchar *) env->GetDirectBufferAddress(y);
        if (data && width > 0 && height > 0) {
            Mat gray(height, width, CV_8UC1, data, rowStride), upright;
            if (rotation == 90) rotate(gray, upright, ROTATE_90_CLOCKWISE);
            else if (rotation == 180) rotate(gray, upright, ROTATE_180);
            else if (rotation == 270) rotate(gray, upright, ROTATE_90_COUNTERCLOCKWISE);
            else upright = gray.clone();
            const Frame live = describe(upright);
            out[0] = (float) live.points.size();
            std::lock_guard<std::mutex> guard(lock);
            if ((int) live.points.size() >= MIN_FEATURES) {
                for (const auto &entry : references) {
                    double dx, dy;
                    int inliers;
                    if (locate(live, entry.second, dx, dy, inliers)) {
                        out.insert(out.end(), {(float) entry.first, (float) dx, (float) dy, (float) inliers});
                    }
                }
            }
        }
    } catch (const std::exception &e) {
        __android_log_print(ANDROID_LOG_ERROR, "Panorama", "Guide: %s", e.what());
    }
    jfloatArray result = env->NewFloatArray((jsize) out.size());
    if (result) env->SetFloatArrayRegion(result, 0, (jsize) out.size(), out.data());
    return result;
}
