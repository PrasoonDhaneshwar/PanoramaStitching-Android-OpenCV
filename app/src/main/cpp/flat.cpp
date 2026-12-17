// Flat mosaic:
//   1. match every pair of photos and fit homographies,
//   2. adjust all of them together (plus one lens distortion term),
//   3. pick the plane view in which the photos look most like rectangles,
//   4. bend all photos jointly so that shared detail lands on the same spot,
//   5. take each area from a photo that is sharp there, find seams and blend,
//   6. straighten to the page if the subject is a sheet of paper, otherwise crop.
#include "flat.h"

#include <android/log.h>
#include <opencv2/calib3d.hpp>
#include <opencv2/features2d.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/stitching/detail/blenders.hpp>
#include <opencv2/stitching/detail/exposure_compensate.hpp>
#include <opencv2/stitching/detail/seam_finders.hpp>
#include <opencv2/video/tracking.hpp>

#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <numeric>
#include <set>
#include <stdexcept>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "Panorama", __VA_ARGS__)

using namespace cv;
using std::vector;

namespace {

std::chrono::steady_clock::time_point started;
double squeeze = 1; // below 1 when a larger picture follows: it makes room for that last, long step

// Moves the bar. Up to 90 the stages are laid out for a result that is blended at once; with a
// full-size pass after them they are squeezed to the start of the bar and blending gets the rest.
void say(double percent) {
    if (squeeze < 1) {
        if (percent <= 90) percent *= squeeze;
        else if (percent <= 97) percent = 90 * squeeze + (percent - 90) * (95 - 90 * squeeze) / 7;
        else percent = 95 + (percent - 97) * 4;
    }
    reportProgress(percent);
}
const double SIFT_SIDE = 1400; // longest side that features are looked for on
const int ROUNDS = 2; // passes of bending the photos onto each other

// Marks a point of the work: moves the bar and notes how long it took to get here
void stage(double percent, const char *name) {
    say(percent);
    LOG("flat %5.1f s  %3.0f %%  %s", std::chrono::duration<double>(std::chrono::steady_clock::now() - started).count(),
        percent, name);
}

// Counts finished pieces of a parallel loop and spreads them over a part of the bar
struct Ticker {
    std::atomic<int> done{0};
    int total;
    double from, to;
    Ticker(int total, double from, double to) : total(std::max(1, total)), from(from), to(to) {}
    ~Ticker() = default;
    void tick() { say(from + (to - from) * std::min(1.0, (double) ++done / total)); }
};

struct Tick {
    Ticker &t;
    explicit Tick(Ticker &t) : t(t) {}
    ~Tick() { t.tick(); }
};

struct Link {
    int a, b, inliers;
    Matx33d H;                 // a -> b, from RANSAC
    vector<Point2d> p, q;      // matched points, centred and divided by the common size
};

struct View {
    Mat src;
    Point2d centre;
    Matx33d H = Matx33d::eye(); // photo -> mosaic plane
    Rect roi;                  // place on the canvas
    Mat img, mask, weight;     // warped photo
};

Point2d project(const Matx33d &H, const Point2d &p) {
    const Vec3d v = H * Vec3d(p.x, p.y, 1);
    return {v[0] / v[2], v[1] / v[2]};
}

Point2d lens(const Point2d &p, double k1) { return p * (1 + k1 * p.dot(p)); }

Matx33d toMatrix(const double *v) {
    return {1 + v[0], v[1], v[2], v[3], 1 + v[4], v[5], v[6], v[7], 1};
}

// ---- step 1 -------------------------------------------------------------------------------

vector<Link> matchPairs(const vector<View> &views, double S) {
    const int n = (int) views.size();
    vector<vector<KeyPoint>> keys(n);
    vector<Mat> descriptors(n);
    // One photo at a time: SIFT works on a doubled copy, so several at once would run a phone out of memory
    Ptr<SIFT> sift = SIFT::create(5000);
    for (int i = 0; i < n; i++) {
        Mat gray;
        cvtColor(views[i].src, gray, COLOR_BGR2GRAY);
        const double k = std::min(1.0, SIFT_SIDE / std::max(gray.cols, gray.rows));
        if (k < 1) resize(gray, gray, Size(), k, k, INTER_AREA);
        sift->detectAndCompute(gray, noArray(), keys[i], descriptors[i]);
        for (KeyPoint &key : keys[i]) key.pt *= (float) (1 / k);
        say(5 + 15.0 * (i + 1) / n);
    }

    stage(20, "features found");
    vector<std::pair<int, int>> pairs;
    for (int a = 0; a < n; a++)
        for (int b = a + 1; b < n; b++)
            if (descriptors[a].rows >= 30 && descriptors[b].rows >= 30) pairs.emplace_back(a, b);

    vector<Link> found(pairs.size(), Link{0, 0, 0, Matx33d::eye(), {}, {}});
    Ticker matching((int) pairs.size(), 20, 36);
    parallel_for_(Range(0, (int) pairs.size()), [&](const Range &range) {
        for (int index = range.start; index < range.end; index++) {
            const Tick counted(matching);
            const int a = pairs[index].first, b = pairs[index].second;
            FlannBasedMatcher matcher(makePtr<flann::KDTreeIndexParams>(5), makePtr<flann::SearchParams>(64));
            vector<vector<DMatch>> knn;
            matcher.knnMatch(descriptors[a], descriptors[b], knn, 2);
            vector<Point2d> p, q;
            for (const auto &m : knn) {
                if (m.size() < 2 || m[0].distance >= 0.75f * m[1].distance) continue;
                p.push_back((Point2d(keys[a][m[0].queryIdx].pt) - views[a].centre) * (1 / S));
                q.push_back((Point2d(keys[b][m[0].trainIdx].pt) - views[b].centre) * (1 / S));
            }
            if (p.size() < 30) continue;
            Mat inlierMask;
            const Mat H = findHomography(p, q, RANSAC, 4.0 / S, inlierMask);
            if (H.empty()) continue;
            vector<int> kept;
            for (int i = 0; i < (int) p.size(); i++)
                if (inlierMask.at<uchar>(i)) kept.push_back(i);
            if (kept.size() < 30 || kept.size() < 8 + 0.15 * p.size()) continue;

            Link link{a, b, (int) kept.size(), Matx33d(H.ptr<double>()), {}, {}};
            RNG rng(1 + index);
            for (int i = (int) kept.size() - 1; i > 0; i--) std::swap(kept[i], kept[rng.uniform(0, i + 1)]);
            for (int i = 0; i < std::min((int) kept.size(), 150); i++) {
                link.p.push_back(p[kept[i]]);
                link.q.push_back(q[kept[i]]);
            }
            found[index] = link;
        }
    }, (double) pairs.size());

    vector<Link> links;
    for (Link &link : found)
        if (link.inliers > 0) links.push_back(std::move(link));
    return links;
}

vector<int> largestGroup(int n, const vector<Link> &links) {
    vector<int> group(n);
    std::iota(group.begin(), group.end(), 0);
    for (bool changed = true; changed;) {
        changed = false;
        for (const Link &l : links) {
            const int low = std::min(group[l.a], group[l.b]);
            if (group[l.a] != low || group[l.b] != low) {
                group[l.a] = group[l.b] = low;
                changed = true;
            }
        }
    }
    vector<int> count(n, 0);
    for (int g : group) count[g]++;
    const int best = (int) (std::max_element(count.begin(), count.end()) - count.begin());
    vector<int> members;
    for (int i = 0; i < n; i++)
        if (group[i] == best) members.push_back(i);
    return members;
}

// ---- step 2 -------------------------------------------------------------------------------

// Error of one link, measured in photo b so that the mosaic cannot shrink to cheat
void linkError(const Link &l, const Matx33d &Ha, const Matx33d &Hb, double k1, double S, double *out) {
    const Matx33d T = Hb.inv() * Ha;
    for (size_t i = 0; i < l.p.size(); i++) {
        const Point2d d = (project(T, lens(l.p[i], k1)) - lens(l.q[i], k1)) * S;
        out[2 * i] = d.x;
        out[2 * i + 1] = d.y;
    }
}

// Returns the shared lens term and leaves the refined matrices in views
double adjust(vector<View> &views, const vector<Link> &links, const vector<int> &others, int ref, double S) {
    const int unknowns = 8 * (int) others.size() + 1;
    vector<int> column(views.size(), -1);
    vector<double> x(unknowns, 0);
    for (size_t j = 0; j < others.size(); j++) {
        column[others[j]] = 8 * (int) j;
        const Matx33d H = views[others[j]].H * (1 / views[others[j]].H(2, 2));
        const double v[8] = {H(0, 0) - 1, H(0, 1), H(0, 2), H(1, 0), H(1, 1) - 1, H(1, 2), H(2, 0), H(2, 1)};
        std::copy(v, v + 8, x.begin() + 8 * j);
    }
    auto matrix = [&](const vector<double> &state, int image) {
        return image == ref ? Matx33d::eye() : toMatrix(&state[column[image]]);
    };
    // Huber-weighted cost, optionally collecting the normal equations
    auto evaluate = [&](const vector<double> &state, Mat *A, Mat *g) {
        double cost = 0;
        const double k1 = state.back();
        for (const Link &l : links) {
            const int m = 2 * (int) l.p.size();
            vector<double> r(m), moved(m), weight(m);
            const Matx33d Ha = matrix(state, l.a), Hb = matrix(state, l.b);
            linkError(l, Ha, Hb, k1, S, r.data());
            for (int i = 0; i < m; i += 2) {
                const double e = std::hypot(r[i], r[i + 1]);
                const double w = e <= 2 ? 1 : 2 / e;
                weight[i] = weight[i + 1] = w;
                cost += w * e * e;
            }
            if (!A) continue;

            vector<int> cols;
            vector<vector<double>> J;
            auto addColumn = [&](int col, const Matx33d &na, const Matx33d &nb, double nk) {
                linkError(l, na, nb, nk, S, moved.data());
                vector<double> d(m);
                for (int i = 0; i < m; i++) d[i] = (moved[i] - r[i]) / 1e-6;
                cols.push_back(col);
                J.push_back(std::move(d));
            };
            for (int side = 0; side < 2; side++) {
                const int image = side == 0 ? l.a : l.b;
                if (image == ref) continue;
                for (int t = 0; t < 8; t++) {
                    double v[8];
                    std::copy_n(&state[column[image]], 8, v);
                    v[t] += 1e-6;
                    const Matx33d H = toMatrix(v);
                    addColumn(column[image] + t, side == 0 ? H : Ha, side == 0 ? Hb : H, k1);
                }
            }
            addColumn(unknowns - 1, Ha, Hb, k1 + 1e-6);
            for (size_t u = 0; u < cols.size(); u++) {
                double gu = 0;
                for (int i = 0; i < m; i++) gu += J[u][i] * weight[i] * r[i];
                g->at<double>(cols[u]) += gu;
                for (size_t v = 0; v < cols.size(); v++) {
                    double s = 0;
                    for (int i = 0; i < m; i++) s += J[u][i] * weight[i] * J[v][i];
                    A->at<double>(cols[u], cols[v]) += s;
                }
            }
        }
        return cost;
    };

    double lambda = 1e-3;
    for (int iteration = 0; iteration < 40; iteration++) {
        Mat A = Mat::zeros(unknowns, unknowns, CV_64F), g = Mat::zeros(unknowns, 1, CV_64F);
        const double cost = evaluate(x, &A, &g);
        Mat damped = A.clone(), step;
        for (int i = 0; i < unknowns; i++) damped.at<double>(i, i) += lambda * (A.at<double>(i, i) + 1e-9);
        if (!solve(damped, -g, step, DECOMP_CHOLESKY)) {
            lambda *= 10;
            continue;
        }
        vector<double> next = x;
        for (int i = 0; i < unknowns; i++) next[i] += step.at<double>(i);
        if (evaluate(next, nullptr, nullptr) < cost) {
            x = next;
            lambda /= 3;
            if (norm(step) < 1e-7) break;
        } else {
            lambda *= 10;
        }
    }
    for (int i : others) views[i].H = matrix(x, i);
    views[ref].H = Matx33d::eye();
    return x.back();
}

// ---- step 3 -------------------------------------------------------------------------------

vector<Point2d> outline(const View &view, double S) {
    vector<Point2d> points;
    const double w = view.src.cols / (2 * S), h = view.src.rows / (2 * S);
    for (int i = -4; i <= 4; i++)
        for (int j = -4; j <= 4; j++)
            if (std::abs(i) == 4 || std::abs(j) == 4 || (i == 0 && j == 0)) points.push_back({i * w / 4, j * h / 4});
    return points;
}

void rectify(vector<View> &views, const vector<int> &used, double S) {
    auto shape = [&](const Vec2d &v) {
        const Matx33d R(1, 0, 0, 0, 1, 0, v[0], v[1], 1);
        vector<double> out;
        for (int i : used) {
            const vector<Point2d> box = outline(views[i], S);
            vector<Point2d> q;
            Point2d mq, mb;
            for (const Point2d &p : box) {
                q.push_back(project(R * views[i].H, p));
                mq += q.back();
                mb += p;
            }
            mq *= 1.0 / box.size();
            mb *= 1.0 / box.size();
            // best rotation and scale of the undistorted rectangle onto what we have
            double a = 0, b = 0, d = 0;
            for (size_t k = 0; k < box.size(); k++) {
                const Point2d pc = box[k] - mb, qc = q[k] - mq;
                a += pc.dot(qc);
                b += pc.x * qc.y - pc.y * qc.x;
                d += pc.dot(pc);
            }
            a /= d;
            b /= d;
            const double size = std::max(std::hypot(a, b), 1e-6);
            for (size_t k = 0; k < box.size(); k++) {
                const Point2d pc = box[k] - mb, qc = q[k] - mq;
                out.push_back((qc.x - (a * pc.x - b * pc.y)) / size);
                out.push_back((qc.y - (b * pc.x + a * pc.y)) / size);
            }
        }
        return out;
    };

    Vec2d v(0, 0);
    for (int iteration = 0; iteration < 30; iteration++) {
        const vector<double> r = shape(v), rx = shape(v + Vec2d(1e-6, 0)), ry = shape(v + Vec2d(0, 1e-6));
        Matx22d A(1e-6, 0, 0, 1e-6);
        Vec2d g(0, 0);
        for (size_t i = 0; i < r.size(); i++) {
            const Vec2d j((rx[i] - r[i]) / 1e-6, (ry[i] - r[i]) / 1e-6);
            A += j * j.t();
            g += j * r[i];
        }
        v -= A.inv() * g;
    }
    const Matx33d R(1, 0, 0, 0, 1, 0, v[0], v[1], 1);

    // undo the average in-plane rotation relative to the photos
    double sine = 0, cosine = 0;
    for (int i : used) {
        views[i].H = R * views[i].H;
        const Point2d d = project(views[i].H, {0.1, 0}) - project(views[i].H, {0, 0});
        const double angle = std::atan2(d.y, d.x);
        sine += std::sin(angle);
        cosine += std::cos(angle);
    }
    const double angle = -std::atan2(sine, cosine);
    const Matx33d level(std::cos(angle), -std::sin(angle), 0, std::sin(angle), std::cos(angle), 0, 0, 0, 1);
    for (int i : used) views[i].H = level * views[i].H;
}

// ---- warping and step 4 -------------------------------------------------------------------

struct Canvas {
    Size size;
    Point2d origin;   // mosaic-plane position of canvas pixel (0,0)
    double scale = 1; // canvas pixels per mosaic-plane unit
    double k1 = 0, S = 1;
};

// Per-photo displacement on a coarse grid over the canvas
struct Mesh {
    int nx = 0, ny = 0;
    double cell = 1;
    vector<vector<Point2d>> d; // one grid per used photo
};

void bilinear(const Mesh &mesh, double x, double y, int idx[4], double w[4]) {
    const double fx = x / mesh.cell, fy = y / mesh.cell;
    const int ix = std::clamp((int) fx, 0, mesh.nx - 2), iy = std::clamp((int) fy, 0, mesh.ny - 2);
    const double tx = fx - ix, ty = fy - iy;
    idx[0] = iy * mesh.nx + ix;
    idx[1] = idx[0] + 1;
    idx[2] = idx[0] + mesh.nx;
    idx[3] = idx[2] + 1;
    w[0] = (1 - tx) * (1 - ty);
    w[1] = tx * (1 - ty);
    w[2] = (1 - tx) * ty;
    w[3] = tx * ty;
}

// Samples the photo straight from the source, so repeated mesh updates never blur it
void warp(View &view, const Canvas &canvas, const Mesh &mesh, const vector<Point2d> &d) {
    const Matx33d inv = view.H.inv();
    Mat mapX(view.roi.size(), CV_32F), mapY(view.roi.size(), CV_32F);
    view.mask.create(view.roi.size(), CV_8U);
    view.weight.create(view.roi.size(), CV_32F);
    const double halfW = view.src.cols / 2.0, halfH = view.src.rows / 2.0;
    parallel_for_(Range(0, view.roi.height), [&](const Range &rows) {
        for (int y = rows.start; y < rows.end; y++) {
            for (int x = 0; x < view.roi.width; x++) {
                int idx[4];
                double w[4];
                const double cx = x + view.roi.x, cy = y + view.roi.y;
                bilinear(mesh, cx, cy, idx, w);
                Point2d moved(cx, cy);
                for (int k = 0; k < 4; k++) moved += d[idx[k]] * w[k];
                const Point2d plane = moved * (1 / canvas.scale) + canvas.origin;
                const Vec3d h = inv * Vec3d(plane.x, plane.y, 1);
                float sx = -1, sy = -1;
                if (h[2] > 0) {
                    const Point2d u(h[0] / h[2], h[1] / h[2]);
                    Point2d p = u;
                    for (int k = 0; k < 5; k++) p = u * (1 / (1 + canvas.k1 * p.dot(p)));
                    sx = (float) (p.x * canvas.S + view.centre.x);
                    sy = (float) (p.y * canvas.S + view.centre.y);
                }
                mapX.at<float>(y, x) = sx;
                mapY.at<float>(y, x) = sy;
                const bool inside = sx >= 1 && sx <= view.src.cols - 2 && sy >= 1 && sy <= view.src.rows - 2;
                view.mask.at<uchar>(y, x) = inside ? 255 : 0;
                // prefer the middle of each photo: least distorted
                const double wx = 1 - std::abs(sx - view.centre.x) / halfW;
                const double wy = 1 - std::abs(sy - view.centre.y) / halfH;
                view.weight.at<float>(y, x) = inside ? (float) std::clamp(std::min(wx, wy), 0.0, 1.0) : -1.f;
            }
        }
    });
    remap(view.src, view.img, mapX, mapY, INTER_CUBIC, BORDER_REPLICATE);
}

struct DataRow {
    int idx[8];
    double coef[8];
    Point2d target;
};

// Least squares for the grid updates by preconditioned conjugate gradients (x and y together)
vector<Point2d> solveMesh(const vector<DataRow> &data, const Mesh &mesh, int photos) {
    const int N = mesh.nx * mesh.ny, total = N * photos;
    const double smooth = 6.0, prior = 0.15;
    vector<std::array<int, 3>> triples;
    for (int p = 0; p < photos; p++)
        for (int y = 0; y < mesh.ny; y++)
            for (int x = 0; x < mesh.nx; x++) {
                const int c = p * N + y * mesh.nx + x;
                if (x > 0 && x < mesh.nx - 1) triples.push_back({c - 1, c, c + 1});
                if (y > 0 && y < mesh.ny - 1) triples.push_back({c - mesh.nx, c, c + mesh.nx});
            }

    vector<Point2d> rhs(total);
    vector<double> diagonal(total, prior);
    for (const DataRow &row : data)
        for (int k = 0; k < 8; k++) {
            rhs[row.idx[k]] += row.target * row.coef[k];
            diagonal[row.idx[k]] += row.coef[k] * row.coef[k];
        }
    const double second[3] = {1, -2, 1};
    for (const auto &t : triples) {
        Point2d current;
        for (int k = 0; k < 3; k++) current += mesh.d[t[k] / N][t[k] % N] * second[k];
        for (int k = 0; k < 3; k++) {
            rhs[t[k]] -= current * (smooth * second[k]);
            diagonal[t[k]] += smooth * second[k] * second[k];
        }
    }
    for (int i = 0; i < total; i++) rhs[i] -= mesh.d[i / N][i % N] * prior;

    auto times = [&](const vector<Point2d> &v) {
        vector<Point2d> out(total);
        for (int i = 0; i < total; i++) out[i] = v[i] * prior;
        for (const DataRow &row : data) {
            Point2d s;
            for (int k = 0; k < 8; k++) s += v[row.idx[k]] * row.coef[k];
            for (int k = 0; k < 8; k++) out[row.idx[k]] += s * row.coef[k];
        }
        for (const auto &t : triples) {
            const Point2d s = v[t[0]] - v[t[1]] * 2 + v[t[2]];
            for (int k = 0; k < 3; k++) out[t[k]] += s * (smooth * second[k]);
        }
        return out;
    };

    vector<Point2d> x(total), r = rhs, z(total), p(total);
    double rz = 0;
    for (int i = 0; i < total; i++) {
        z[i] = r[i] * (1 / diagonal[i]);
        p[i] = z[i];
        rz += r[i].dot(z[i]);
    }
    const double stop = rz * 1e-10;
    for (int iteration = 0; iteration < 500 && rz > stop; iteration++) {
        const vector<Point2d> Ap = times(p);
        double pAp = 0;
        for (int i = 0; i < total; i++) pAp += p[i].dot(Ap[i]);
        if (pAp <= 0) break;
        const double alpha = rz / pAp;
        double next = 0;
        for (int i = 0; i < total; i++) {
            x[i] += p[i] * alpha;
            r[i] -= Ap[i] * alpha;
            z[i] = r[i] * (1 / diagonal[i]);
            next += r[i].dot(z[i]);
        }
        for (int i = 0; i < total; i++) p[i] = z[i] + p[i] * (next / rz);
        rz = next;
    }
    return x;
}

void alignMesh(vector<View> &views, const vector<int> &used, const Canvas &canvas, Mesh &mesh) {
    const int N = mesh.nx * mesh.ny;
    const double half = 0.5; // flow on half-size images is several times quicker and nearly as exact
    const int step = std::max(4, cvRound(canvas.scale / 100 * half));
    const double reach = canvas.scale / 50 * half;
    vector<std::pair<int, int>> pairs;
    for (int ia = 0; ia < (int) used.size(); ia++)
        for (int ib = ia + 1; ib < (int) used.size(); ib++)
            if ((views[used[ia]].roi & views[used[ib]].roi).area() >= 40000) pairs.emplace_back(ia, ib);

    for (int round = 0; round < ROUNDS; round++) {
        const double begin = 42 + 15.0 * round;
        Ticker flowing((int) pairs.size(), begin, begin + 12);
        vector<Mat> gray(used.size());
        for (size_t i = 0; i < used.size(); i++) cvtColor(views[used[i]].img, gray[i], COLOR_BGR2GRAY);
        vector<vector<DataRow>> found(pairs.size());
        parallel_for_(Range(0, (int) pairs.size()), [&](const Range &range) {
            Ptr<DISOpticalFlow> dis = DISOpticalFlow::create(DISOpticalFlow::PRESET_MEDIUM);
            dis->setFinestScale(1);
            for (int index = range.start; index < range.end; index++) {
                const Tick counted(flowing);
                const int ia = pairs[index].first, ib = pairs[index].second;
                const View &a = views[used[ia]], &b = views[used[ib]];
                const Rect shared = a.roi & b.roi;
                const Rect inA = shared - a.roi.tl(), inB = shared - b.roi.tl();
                Mat over = a.mask(inA) & b.mask(inB);
                if (countNonZero(over) < 40000) continue;
                const Rect box = boundingRect(over);
                over = over(box);
                Mat fullA(box.size(), CV_8U, Scalar(128)), fullB(box.size(), CV_8U, Scalar(128));
                gray[ia](inA)(box).copyTo(fullA, over);
                gray[ib](inB)(box).copyTo(fullB, over);
                Mat ga, gb, valid;
                resize(fullA, ga, Size(), half, half, INTER_AREA);
                resize(fullB, gb, ga.size(), 0, 0, INTER_AREA);
                resize(over, valid, ga.size(), 0, 0, INTER_NEAREST);
                if (ga.cols < 64 || ga.rows < 64) continue;
                Mat forward, backward, texture;
                dis->calc(ga, gb, forward);
                dis->calc(gb, ga, backward);
                Laplacian(ga, texture, CV_32F, 3);
                texture = abs(texture);
                GaussianBlur(texture, texture, Size(), 3);
                for (int y = 4; y < ga.rows - 4; y += step) {
                    for (int x = 4; x < ga.cols - 4; x += step) {
                        const Point2f f = forward.at<Point2f>(y, x);
                        const int qx = std::clamp((int) (x + f.x), 0, ga.cols - 1);
                        const int qy = std::clamp((int) (y + f.y), 0, ga.rows - 1);
                        const Point2f back = f + backward.at<Point2f>(qy, qx);
                        if (!valid.at<uchar>(y, x) || !valid.at<uchar>(qy, qx) || std::hypot(back.x, back.y) >= 1.0
                            || std::hypot(f.x, f.y) >= reach || texture.at<float>(y, x) <= 12)
                            continue;
                        DataRow row{};
                        int idx[4];
                        double w[4];
                        bilinear(mesh, x / half + box.x + shared.x, y / half + box.y + shared.y, idx, w);
                        for (int k = 0; k < 4; k++) {
                            row.idx[k] = ib * N + idx[k];
                            row.coef[k] = w[k];
                            row.idx[k + 4] = ia * N + idx[k];
                            row.coef[k + 4] = -w[k];
                        }
                        row.target = Point2d(f.x, f.y) * (1 / half);
                        found[index].push_back(row);
                    }
                }
            }
        }, (double) pairs.size());

        vector<DataRow> data;
        for (const auto &rows : found) data.insert(data.end(), rows.begin(), rows.end());
        if (data.empty()) return;
        const vector<Point2d> delta = solveMesh(data, mesh, (int) used.size());
        for (size_t i = 0; i < used.size(); i++) {
            for (int k = 0; k < N; k++) mesh.d[i][k] += delta[i * N + k];
            warp(views[used[i]], canvas, mesh, mesh.d[i]);
        }
        stage(begin + 15, "alignment round done");
    }
}

// ---- step 5 -------------------------------------------------------------------------------

// Cameras pick exposure and white balance per shot; without this, pieces of a darker shot show as blotches
cv::Ptr<detail::BlocksChannelsCompensator> matchExposure(vector<View> &views, const vector<int> &used) {
    double largest = 1;
    for (int i : used) largest = std::max(largest, (double) views[i].roi.area());
    const double s = std::min(1.0, std::sqrt(2e5 / largest));
    vector<UMat> small(used.size()), masks(used.size());
    vector<Point> corners(used.size());
    for (size_t i = 0; i < used.size(); i++) {
        const View &v = views[used[i]];
        Mat image, mask;
        resize(v.img, image, Size(), s, s, INTER_AREA);
        resize(v.mask, mask, image.size(), 0, 0, INTER_NEAREST);
        image.copyTo(small[i]);
        mask.copyTo(masks[i]);
        corners[i] = Point(cvRound(v.roi.x * s), cvRound(v.roi.y * s));
    }
    auto compensator = makePtr<detail::BlocksChannelsCompensator>(48, 48);
    compensator->ExposureCompensator::feed(corners, small, masks);
    for (size_t i = 0; i < used.size(); i++) {
        View &v = views[used[i]];
        compensator->apply((int) i, v.roi.tl(), v.img, v.mask);
    }
    return compensator;
}

// What is left to do once every photo knows which part of the mosaic is its own
struct Plan {
    cv::Ptr<detail::BlocksChannelsCompensator> exposure;
    vector<UMat> seams; // per used photo, at a low resolution
    vector<Mat> gains;  // per used photo, the smooth brightness correction from evenLight
};

void applyGain(Mat &image, const Mat &gain) {
    Mat full;
    resize(gain, full, image.size(), 0, 0, INTER_LINEAR);
    multiply(image, full, image, 1, CV_8UC3);
}

// One gain per photo or per block leaves the light falling off towards the corners, which on a plain
// wall shows as patches where pieces of different shots meet. So every photo is brought, smoothly,
// to what all the photos covering a spot agree on, colour by colour, as the camera also picks another
// white balance for each shot. All of it on a thumbnail of the mosaic.
vector<Mat> evenLight(const vector<View> &views, const vector<int> &used, const Canvas &canvas) {
    const double s = std::min(1.0, 240.0 / std::max(canvas.size.width, canvas.size.height));
    const Size whole(cvRound(canvas.size.width * s) + 2, cvRound(canvas.size.height * s) + 2);
    vector<Mat> light(used.size()), cover(used.size()), trust(used.size()), gains(used.size());
    vector<Rect> place(used.size());
    for (size_t i = 0; i < used.size(); i++) {
        const View &v = views[used[i]];
        place[i] = Rect(cvFloor(v.roi.x * s), cvFloor(v.roi.y * s),
                        std::max(1, cvRound(v.roi.width * s)), std::max(1, cvRound(v.roi.height * s)))
                   & Rect(Point(), whole);
        Mat colour, value, inside, weight;
        v.img.copyTo(colour);
        colour.setTo(Scalar::all(0), v.mask == 0);
        colour.convertTo(value, CV_32F);
        v.mask.convertTo(inside, CV_32F, 1.0 / 255);
        resize(value, light[i], place[i].size(), 0, 0, INTER_AREA);
        resize(inside, cover[i], place[i].size(), 0, 0, INTER_AREA);
        Mat covered;
        cvtColor(Mat(max(cover[i], 1e-6)), covered, COLOR_GRAY2BGR);
        divide(light[i], covered, light[i]);
        max(v.weight, 0.0, weight);
        weight += 0.05;
        multiply(weight, weight, weight);
        weight.setTo(0, v.mask == 0);
        resize(weight, trust[i], place[i].size(), 0, 0, INTER_AREA);
        gains[i] = Mat(place[i].size(), CV_32FC3, Scalar::all(1));
    }
    const double sigma = std::max(whole.width, whole.height) / 30.0;
    for (int round = 0; round < 4; round++) {
        Mat sum = Mat::zeros(whole, CV_32FC3), weights(whole, CV_32F, Scalar(1e-6));
        for (size_t i = 0; i < used.size(); i++) {
            Mat three, lit = light[i].mul(gains[i]);
            cvtColor(trust[i], three, COLOR_GRAY2BGR);
            lit = lit.mul(three);
            Mat sumRegion = sum(place[i]), weightRegion = weights(place[i]);
            sumRegion += lit;
            weightRegion += trust[i];
        }
        Mat three;
        cvtColor(weights, three, COLOR_GRAY2BGR);
        divide(sum, three, sum);
        for (size_t i = 0; i < used.size(); i++) {
            Mat ratio, known, lit = light[i].mul(gains[i]);
            max(lit, Scalar::all(1), lit);
            divide(sum(place[i]), lit, ratio);
            // Far apart means the photos show different things there, not different light. A wider band
            // let sky and leaves, seen in different photos, pull a lilac cast into plain skies.
            Mat overall, knownColour;
            cvtColor(ratio, overall, COLOR_BGR2GRAY);
            const Mat usable = (cover[i] > 0.9) & (overall > 0.88) & (overall < 1.14);
            usable.convertTo(known, CV_32F, 1.0 / 255);
            cvtColor(known, knownColour, COLOR_GRAY2BGR);
            multiply(ratio, knownColour, ratio);
            GaussianBlur(ratio, ratio, Size(), sigma);
            GaussianBlur(known, known, Size(), sigma);
            cvtColor(Mat(max(known, 1e-6)), knownColour, COLOR_GRAY2BGR);
            divide(ratio, knownColour, ratio);
            ratio.setTo(Scalar::all(1), known < 1e-3);
            gains[i] = gains[i].mul(ratio);
            max(gains[i], Scalar::all(0.65), gains[i]);
            min(gains[i], Scalar::all(1.5), gains[i]);
            // A white balance differs by little. Anything more comes from the photos showing different
            // things in a spot, and would tint leaves and floors.
            Mat mean, grey, low, high;
            transform(gains[i], mean, Matx13f(1.f / 3, 1.f / 3, 1.f / 3));
            cvtColor(mean, grey, COLOR_GRAY2BGR);
            multiply(grey, Scalar::all(0.91), low);
            multiply(grey, Scalar::all(1.09), high);
            max(gains[i], low, gains[i]);
            min(gains[i], high, gains[i]);
        }
    }
    return gains;
}

Plan plan(vector<View> &views, const vector<int> &used, const Canvas &canvas) {
    stage(72, "composite starts");
    Plan result;
    result.exposure = matchExposure(views, used);
    result.gains = evenLight(views, used, canvas);
    stage(75, "exposure matched");
    vector<Mat> sharp(used.size()), tone(used.size());
    Mat top(canvas.size, CV_32F, Scalar(1e-6));
    // what most photos, trusted by how central the spot is in them, say its brightness is
    Mat toneSum = Mat::zeros(canvas.size, CV_32F), toneWeight(canvas.size, CV_32F, Scalar(1e-6));
    for (size_t i = 0; i < used.size(); i++) {
        View &v = views[used[i]];
        Mat gray;
        cvtColor(v.img, gray, COLOR_BGR2GRAY);
        Laplacian(gray, sharp[i], CV_32F, 3);
        sharp[i] = abs(sharp[i]);
        sharp[i].setTo(0, v.mask == 0);
        GaussianBlur(sharp[i], sharp[i], Size(), canvas.scale / 85);
        Mat region = top(v.roi);
        max(region, sharp[i], region);

        // local brightness, blurred only over pixels the photo really has
        Mat value, cover, trust, little;
        resize(gray, little, Size(), 0.25, 0.25, INTER_AREA);
        little.convertTo(value, CV_32F);
        resize(v.mask, little, little.size(), 0, 0, INTER_AREA);
        little.convertTo(cover, CV_32F, 1.0 / 255);
        multiply(value, cover, value);
        GaussianBlur(value, value, Size(), canvas.scale / 340);
        GaussianBlur(cover, cover, Size(), canvas.scale / 340);
        max(cover, 1e-6, cover);
        divide(value, cover, value);
        resize(value, value, gray.size(), 0, 0, INTER_LINEAR);
        value.convertTo(tone[i], CV_8U);
        max(v.weight, 0.0, trust);
        trust += 0.05;
        multiply(trust, trust, trust);
        trust.setTo(0, v.mask == 0);
        multiply(value, trust, value);
        Mat sumRegion = toneSum(v.roi), weightRegion = toneWeight(v.roi);
        sumRegion += value;
        weightRegion += trust;
        say(75 + 6.0 * (i + 1) / used.size());
    }
    stage(81, "sharpness and tone measured");
    divide(toneSum, toneWeight, toneSum);
    toneWeight.release();
    Mat best(canvas.size, CV_32F, Scalar(-1)), owner(canvas.size, CV_8U, Scalar(255));
    for (size_t i = 0; i < used.size(); i++) {
        View &v = views[used[i]];
        Mat ratio, score, w;
        divide(sharp[i], top(v.roi), ratio);
        pow(ratio, 4, ratio);
        min(v.weight, 1.0, w);
        max(w, 0.0, w);
        w += 0.15;
        multiply(w, ratio, score);
        // a shadowed or differently exposed copy of a spot would show as a blotch
        Mat off, limit;
        tone[i].convertTo(off, CV_32F);
        off -= toneSum(v.roi);
        toneSum(v.roi).convertTo(limit, CV_32F, 0.12, 8);
        divide(off, limit, off);
        multiply(off, off, off);
        exp(-off, off);
        multiply(score, off, score);
        tone[i].release();
        Mat region = best(v.roi);
        const Mat better = (score > region) & v.mask;
        score.copyTo(region, better);
        owner(v.roi).setTo((int) i, better);
        sharp[i].release();
        say(81 + 3.0 * (i + 1) / used.size());
    }
    stage(84, "owners chosen");
    best.release();
    top.release();

    // seams are searched at low resolution, which is what keeps this step quick
    double largest = 1;
    for (int i : used) largest = std::max(largest, (double) views[i].roi.area());
    const double s = std::min(1.0, std::sqrt(2e5 / largest));
    // How far a seam may stray into what another photo owns. With room to spare it can go round a near
    // thing, such as a railing, instead of cutting it where the photos disagree about where it is.
    const int margin = std::max(3, cvRound(canvas.scale / 8)) | 1;
    vector<UMat> small(used.size()), seamMasks(used.size());
    vector<Point> corners(used.size());
    for (size_t i = 0; i < used.size(); i++) {
        const View &v = views[used[i]];
        Mat own;
        dilate(owner(v.roi) == (int) i, own, getStructuringElement(MORPH_RECT, Size(margin, margin)));
        own &= v.mask;
        Mat image, mask, imageF;
        resize(v.img, image, Size(), s, s, INTER_AREA);
        resize(own, mask, image.size(), 0, 0, INTER_NEAREST);
        image.convertTo(imageF, CV_32F);
        imageF.copyTo(small[i]);
        mask.copyTo(seamMasks[i]);
        corners[i] = Point(cvRound(v.roi.x * s), cvRound(v.roi.y * s));
    }
    detail::GraphCutSeamFinder finder(detail::GraphCutSeamFinderBase::COST_COLOR_GRAD);
    finder.find(small, corners, seamMasks);
    stage(90, "seams found");
    result.seams = seamMasks;
    return result;
}

void finish(detail::MultiBandBlender &blender, Mat &out, Mat &outMask) {
    stage(97, "blending");
    Mat blended;
    blender.blend(blended, outMask);
    blended.convertTo(out, CV_8U);
    out.setTo(Scalar::all(0), outMask == 0);
}

// The mosaic from the photos as they were worked on
void blendLow(const vector<View> &views, const vector<int> &used, const Canvas &canvas, const Plan &plan,
              Mat &out, Mat &outMask) {
    detail::MultiBandBlender blender(false, 4);
    blender.prepare(Rect(Point(), canvas.size));
    for (size_t i = 0; i < used.size(); i++) {
        const View &v = views[used[i]];
        Mat mask, image16;
        dilate(plan.seams[i], mask, Mat());
        resize(mask, mask, v.roi.size(), 0, 0, INTER_LINEAR);
        mask &= v.mask;
        // only now, so that which photo owns what is decided on the photos as they are
        Mat lit = v.img.clone();
        applyGain(lit, plan.gains[i]);
        lit.convertTo(image16, CV_16S);
        blender.feed(image16, mask, v.roi.tl());
        say(90 + 7.0 * (i + 1) / used.size());
    }
    finish(blender, out, outMask);
}

// The same mosaic, f times larger in each direction, from the photos as the camera took them.
// They are warped and blended one at a time, so the photos themselves never all sit in memory.
void blendFull(const vector<View> &views, const vector<int> &used, const Canvas &canvas, const Mesh &mesh,
               const Plan &plan, const std::function<Mat(int)> &load, double f, Mat &out, Mat &outMask) {
    Canvas big = canvas;
    big.scale *= f;
    big.size = Size((int) std::ceil(canvas.size.width * f), (int) std::ceil(canvas.size.height * f));
    Mesh bigMesh = mesh;
    bigMesh.cell *= f;
    for (auto &grid : bigMesh.d)
        for (Point2d &p : grid) p *= f;

    detail::MultiBandBlender blender(false, 4);
    blender.prepare(Rect(Point(), big.size));
    for (size_t i = 0; i < used.size(); i++) {
        const View &small = views[used[i]];
        View v;
        v.src = load(used[i]);
        if (v.src.empty()) throw std::runtime_error("photo could not be read again");
        v.centre = Point2d(v.src.cols / 2.0, v.src.rows / 2.0);
        v.H = small.H;
        v.roi = Rect(Point(cvRound(small.roi.x * f), cvRound(small.roi.y * f)),
                     Point(cvRound((small.roi.x + small.roi.width) * f), cvRound((small.roi.y + small.roi.height) * f)))
                & Rect(Point(), big.size);
        Canvas own = big;
        own.S = canvas.S * v.src.cols / (double) small.src.cols;
        warp(v, own, bigMesh, bigMesh.d[i]);
        v.src.release();
        v.weight.release();
        plan.exposure->apply((int) i, v.roi.tl(), v.img, v.mask);
        applyGain(v.img, plan.gains[i]);
        Mat mask, image16;
        dilate(plan.seams[i], mask, Mat());
        resize(mask, mask, v.roi.size(), 0, 0, INTER_LINEAR);
        mask &= v.mask;
        v.img.convertTo(image16, CV_16S);
        v.img.release();
        blender.feed(image16, mask, v.roi.tl());
        say(90 + 7.0 * (i + 1) / used.size());
    }
    finish(blender, out, outMask);
}

// ---- step 6 -------------------------------------------------------------------------------

bool straightenPage(const Mat &image, const Mat &valid, Mat &page) {
    const double k = 1000.0 / std::max(image.cols, image.rows);
    Mat small, hsv, paper;
    resize(image, small, Size(), k, k, INTER_AREA);
    cvtColor(small, hsv, COLOR_BGR2HSV);
    inRange(hsv, Scalar(0, 0, 106), Scalar(180, 69, 255), paper);
    morphologyEx(paper, paper, MORPH_CLOSE, getStructuringElement(MORPH_RECT, Size(25, 25)));
    morphologyEx(paper, paper, MORPH_OPEN, getStructuringElement(MORPH_RECT, Size(9, 9)));
    vector<vector<Point>> contours;
    findContours(paper, contours, RETR_EXTERNAL, CHAIN_APPROX_SIMPLE);
    if (contours.empty()) return false;
    const auto largest = std::max_element(contours.begin(), contours.end(),
                                          [](const vector<Point> &a, const vector<Point> &b) {
                                              return contourArea(a) < contourArea(b);
                                          });
    vector<Point> hull, quad;
    convexHull(*largest, hull);
    for (double eps = 0.005; eps < 0.1 && quad.size() != 4; eps += 0.0016)
        approxPolyDP(hull, quad, eps * arcLength(hull, true), true);
    if (quad.size() != 4) return false;
    // Only treat it as a page if the sheet fills most of the picture and really is four-sided
    if (contourArea(quad) < 0.55 * countNonZero(valid) * k * k) return false;
    if (contourArea(*largest) < 0.9 * contourArea(quad)) return false;
    // A page lies wholly inside the photos. A pale wall or sky can pass for one, and straightening it
    // would stretch the empty corners of the mosaic into the picture.
    Mat inQuad = Mat::zeros(small.size(), CV_8U), inside;
    fillConvexPoly(inQuad, quad, Scalar(255));
    resize(valid, inside, small.size(), 0, 0, INTER_NEAREST);
    if (countNonZero(inQuad & (inside == 0)) > 0.005 * countNonZero(inQuad)) return false;

    vector<Point2f> corners;
    Point2f centre;
    for (const Point &p : quad) {
        corners.push_back(Point2f(p) * (float) (1 / k));
        centre += corners.back() * 0.25f;
    }
    std::sort(corners.begin(), corners.end(), [&](const Point2f &a, const Point2f &b) {
        return std::atan2(a.y - centre.y, a.x - centre.x) < std::atan2(b.y - centre.y, b.x - centre.x);
    });
    const int w = (int) std::max(norm(corners[1] - corners[0]), norm(corners[2] - corners[3]));
    const int h = (int) std::max(norm(corners[3] - corners[0]), norm(corners[2] - corners[1]));
    const vector<Point2f> target = {{0, 0}, {w - 1.f, 0}, {w - 1.f, h - 1.f}, {0, h - 1.f}};
    warpPerspective(image, page, getPerspectiveTransform(corners, target), Size(w, h), INTER_CUBIC);
    return true;
}

} // namespace

Rect largestInnerRect(const Mat &mask) {
    const int f = 4;
    Mat m;
    resize(mask, m, Size(mask.cols / f, mask.rows / f), 0, 0, INTER_AREA);
    m = m > 0;
    erode(m, m, Mat());
    vector<int> height(m.cols, 0);
    Rect best;
    for (int y = 0; y < m.rows; y++) {
        for (int x = 0; x < m.cols; x++) height[x] = m.at<uchar>(y, x) ? height[x] + 1 : 0;
        vector<std::pair<int, int>> stack; // start column, height
        for (int x = 0; x <= m.cols; x++) {
            const int current = x < m.cols ? height[x] : 0;
            int start = x;
            while (!stack.empty() && stack.back().second >= current) {
                const int sx = stack.back().first, sh = stack.back().second;
                stack.pop_back();
                if (sh * (x - sx) > best.area()) best = Rect(sx, y - sh + 1, x - sx, sh);
                start = sx;
            }
            stack.emplace_back(start, current);
        }
    }
    return {best.x * f, best.y * f, best.width * f, best.height * f};
}

int stitchFlat(const vector<Mat> &images, Mat &result, bool crop, const std::function<Mat(int)> &fullSize,
               double maxPixels) {
    started = std::chrono::steady_clock::now();
    squeeze = fullSize && maxPixels > 0 ? 0.72 : 1;
    stage(4, "photos loaded");
    vector<View> views(images.size());
    double S = 1;
    for (size_t i = 0; i < images.size(); i++) {
        views[i].src = images[i];
        views[i].centre = Point2d(images[i].cols / 2.0, images[i].rows / 2.0);
        S = std::max({S, (double) images[i].cols, (double) images[i].rows});
    }

    const vector<Link> all = matchPairs(views, S);
    const vector<int> used = largestGroup((int) views.size(), all);
    stage(36, "photos matched");
    LOG("flat: %zu of %zu photos connected", used.size(), views.size());
    if (used.size() < 2 || used.size() > 250) return 0;
    const std::set<int> member(used.begin(), used.end());
    vector<Link> links;
    vector<int> degree(views.size(), 0);
    for (const Link &l : all) {
        if (!member.count(l.a)) continue;
        links.push_back(l);
        degree[l.a] += l.inliers;
        degree[l.b] += l.inliers;
    }

    // start from the best connected photo and chain outwards along the strongest links
    const int ref = (int) (std::max_element(degree.begin(), degree.end()) - degree.begin());
    std::set<int> placed = {ref};
    while (placed.size() < used.size()) {
        const Link *best = nullptr;
        for (const Link &l : links)
            if (placed.count(l.a) != placed.count(l.b) && (!best || l.inliers > best->inliers)) best = &l;
        if (placed.count(best->a)) {
            views[best->b].H = views[best->a].H * best->H.inv();
            placed.insert(best->b);
        } else {
            views[best->a].H = views[best->b].H * best->H;
            placed.insert(best->a);
        }
    }
    vector<int> others;
    for (int i : used)
        if (i != ref) others.push_back(i);

    Canvas canvas;
    canvas.S = S;
    canvas.k1 = adjust(views, links, others, ref, S);
    stage(37, "positions adjusted");
    rectify(views, used, S);

    // canvas bounds, limited so that a phone can hold all warped photos in memory
    Point2d lo(1e9, 1e9), hi(-1e9, -1e9);
    vector<std::pair<Point2d, Point2d>> bounds(views.size());
    double covered = 0;
    for (int i : used) {
        Point2d a(1e9, 1e9), b(-1e9, -1e9);
        for (const Point2d &p : outline(views[i], S)) {
            const Point2d q = project(views[i].H, lens(p, canvas.k1));
            a = Point2d(std::min(a.x, q.x), std::min(a.y, q.y));
            b = Point2d(std::max(b.x, q.x), std::max(b.y, q.y));
        }
        bounds[i] = {a, b};
        lo = Point2d(std::min(lo.x, a.x), std::min(lo.y, a.y));
        hi = Point2d(std::max(hi.x, b.x), std::max(hi.y, b.y));
        covered += (b.x - a.x) * (b.y - a.y);
    }
    lo -= Point2d(0.01, 0.01);
    hi += Point2d(0.01, 0.01);
    const double longest = std::max(hi.x - lo.x, hi.y - lo.y);
    if (!(longest > 0) || longest > 60) return 0; // the geometry blew up
    canvas.scale = std::min({S, 5000 / longest, std::sqrt(40e6 / covered)});
    canvas.origin = lo;
    canvas.size = Size((int) std::ceil((hi.x - lo.x) * canvas.scale), (int) std::ceil((hi.y - lo.y) * canvas.scale));

    Mesh mesh;
    mesh.cell = canvas.scale / 10;
    mesh.nx = (int) (canvas.size.width / mesh.cell) + 2;
    mesh.ny = (int) (canvas.size.height / mesh.cell) + 2;
    mesh.d.assign(used.size(), vector<Point2d>(mesh.nx * mesh.ny));
    for (size_t j = 0; j < used.size(); j++) {
        View &v = views[used[j]];
        const Point2d a = (bounds[used[j]].first - lo) * canvas.scale, b = (bounds[used[j]].second - lo) * canvas.scale;
        const int pad = cvRound(canvas.scale / 50);
        v.roi = Rect(Point((int) a.x - pad, (int) a.y - pad), Point((int) b.x + pad, (int) b.y + pad))
                & Rect(Point(), canvas.size);
        warp(v, canvas, mesh, mesh.d[j]);
        say(37 + 5.0 * (j + 1) / used.size());
    }
    stage(42, "photos warped");
    alignMesh(views, used, canvas, mesh);

    const Plan blendPlan = plan(views, used, canvas);
    Mat mosaic, mask;
    bool full = false;
    if (fullSize && maxPixels > 0) {
        // as large as the camera's photos allow, but within what the phone can spare
        const Mat first = fullSize(used[0]);
        const double camera = first.empty() ? 1 : first.cols / (double) views[used[0]].src.cols;
        const double f = std::min(S * camera / canvas.scale, std::sqrt(maxPixels / canvas.size.area()));
        LOG("flat: full size x%.2f", f);
        if (f >= 1.15) {
            try {
                blendFull(views, used, canvas, mesh, blendPlan, fullSize, f, mosaic, mask);
                full = true;
            } catch (const std::exception &e) { // too little memory, or a photo that cannot be read again
                LOG("flat: full size failed (%s), keeping the smaller picture", e.what());
            }
        }
    }
    if (!full) blendLow(views, used, canvas, blendPlan, mosaic, mask);
    stage(98, "blended");
    if (!crop) result = mosaic;
    else if (!straightenPage(mosaic, mask, result)) result = mosaic(largestInnerRect(mask)).clone();
    return (int) used.size();
}
