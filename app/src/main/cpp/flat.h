#pragma once
#include <opencv2/core.hpp>
#include <vector>

// Joins overlapping photos of a flat subject. Returns how many photos were used, or 0 on failure.
int stitchFlat(const std::vector<cv::Mat> &images, cv::Mat &result);

// The largest rectangle that lies completely inside the mask.
cv::Rect largestInnerRect(const cv::Mat &mask);
