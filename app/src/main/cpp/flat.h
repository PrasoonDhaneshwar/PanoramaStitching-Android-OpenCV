#pragma once
#include <opencv2/core.hpp>
#include <functional>
#include <vector>

// Tells how far the current stitching has come, 0 to 100. Never goes back; safe from any thread.
void reportProgress(double percent);

// Joins overlapping photos of a flat subject. Returns how many photos were used, or 0 on failure.
// Without crop the whole mosaic is kept, ragged edges included.
// The photos in `images` are what the joining is worked out on. If `fullSize` is given and
// `maxPixels` is above zero, the result is then built again from the photos as the camera took them,
// up to that many pixels; if that runs out of memory the smaller result is kept.
int stitchFlat(const std::vector<cv::Mat> &images, cv::Mat &result, bool crop,
               const std::function<cv::Mat(int)> &fullSize = nullptr, double maxPixels = 0);

// The largest rectangle that lies completely inside the mask.
cv::Rect largestInnerRect(const cv::Mat &mask);
