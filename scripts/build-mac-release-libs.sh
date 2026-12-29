#!/bin/bash
# Adds arm64 Release variants to libraries prepared with "skip-release".
# For Qt, delete Libraries/qt_*/CMakeCache.txt first, otherwise the Debug configuration is kept.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LIBS="$ROOT/Libraries"
PREFIX="$LIBS/local"
QT=6.12.1
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
SDKROOT="$(xcrun --sdk macosx --show-sdk-path)"
export SDKROOT MACOSX_DEPLOYMENT_TARGET=12.0 CMAKE_GENERATOR=Ninja

if [ ! -f "$PREFIX/Qt-$QT/lib/libQt6Widgets.a" ]; then
    cd "$LIBS/qt_$QT"
    ./configure -prefix "$PREFIX/Qt-$QT" -release -opensource -confirm-license \
        -static -no-framework -opengl desktop -no-openssl -securetransport -system-webp \
        -I "$PREFIX/include" -no-feature-futimens -no-feature-brotli -no-feature-cxx17_filesystem \
        -platform macx-clang -- \
        -DCMAKE_OSX_ARCHITECTURES=arm64 -DCMAKE_OSX_SYSROOT="$SDKROOT" \
        -DCMAKE_OSX_DEPLOYMENT_TARGET="$MACOSX_DEPLOYMENT_TARGET" -DCMAKE_PREFIX_PATH="$PREFIX" \
        -DQT_NO_HANDLE_APPLE_SINGLE_ARCH_CROSS_COMPILING=ON -DQT_SYNC_HEADERS_AT_CONFIGURE_TIME=ON
    cmake --build .
    cmake --install .
fi

if [ ! -f "$LIBS/tg_owt/out/Release/libtg_owt.a" ]; then
    cd "$LIBS/tg_owt"
    cmake -S . -B out/Release -DCMAKE_BUILD_TYPE=Release -DCMAKE_OSX_ARCHITECTURES=arm64 \
        -DTG_OWT_BUILD_AUDIO_BACKENDS=OFF -DTG_OWT_SPECIAL_TARGET=mac \
        -DTG_OWT_LIBJPEG_INCLUDE_PATH="$PREFIX/include" -DTG_OWT_OPENSSL_INCLUDE_PATH="$LIBS/openssl3/include" \
        -DTG_OWT_OPUS_INCLUDE_PATH="$PREFIX/include/opus" -DTG_OWT_LIBVPX_INCLUDE_PATH="$PREFIX/include" \
        -DTG_OWT_OPENH264_INCLUDE_PATH="$PREFIX/include" -DTG_OWT_FFMPEG_INCLUDE_PATH="$PREFIX/include" \
        -DTG_OWT_DAV1D_INCLUDE_PATH="$PREFIX/include"
    cmake --build out/Release
fi

cmake -S "$LIBS/rnnoise" -B "$LIBS/rnnoise/out/Release" -DCMAKE_BUILD_TYPE=Release -DCMAKE_OSX_ARCHITECTURES=arm64
cmake --build "$LIBS/rnnoise/out/Release"

cd "$LIBS/tde2e"
cmake -S . -B out/Release -DCMAKE_BUILD_TYPE=Release -DCMAKE_OSX_ARCHITECTURES=arm64 \
    -DOPENSSL_FOUND=1 -DOPENSSL_INCLUDE_DIR="$LIBS/openssl3/include" \
    -DOPENSSL_SSL_LIBRARY="$LIBS/openssl3/libssl.a" -DOPENSSL_CRYPTO_LIBRARY="$LIBS/openssl3/libcrypto.a" \
    -DZLIB_FOUND=1 -DZLIB_LIBRARIES="$PREFIX/lib/libz.a" -DTD_E2E_ONLY=ON
cmake --build out/Release
echo "Release libraries ready"
