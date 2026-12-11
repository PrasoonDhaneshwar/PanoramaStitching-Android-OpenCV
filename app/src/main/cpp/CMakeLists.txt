cmake_minimum_required(VERSION 3.22)
project(MyLibs CXX)

# The official OpenCV Android SDK; app/build.gradle passes OpenCV_DIR from local.properties.
# Its static libraries are used because the Maven AAR leaves out the stitching module.
set(OpenCV_STATIC ON)
find_package(OpenCV REQUIRED COMPONENTS stitching calib3d features2d video imgcodecs imgproc core)

add_library(MyLibs SHARED native.cpp flat.cpp guide.cpp)
# The alignment loops are unusably slow without optimisation, so keep it on in debug builds too
target_compile_options(MyLibs PRIVATE -O3)
target_link_libraries(MyLibs ${OpenCV_LIBS} log)
target_link_options(MyLibs PRIVATE -Wl,-z,max-page-size=16384)
