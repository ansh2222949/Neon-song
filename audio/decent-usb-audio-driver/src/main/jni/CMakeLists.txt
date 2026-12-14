cmake_minimum_required(VERSION 3.22.1)
project("decent_usb_audio" C CXX)

set(CMAKE_CXX_STANDARD 17)

# USB isochronous driver only. Neon Song keeps its own Media3 FLAC decoder;
# the decent NativeAudioEngine / libFLAC path is not built.
add_library(decent_usb_audio SHARED
    usb-audio-output.cpp
)

find_library(log-lib log)
target_link_libraries(decent_usb_audio ${log-lib})
target_include_directories(decent_usb_audio PRIVATE "../../../../../app/src/main/cpp")
target_compile_options(decent_usb_audio PRIVATE
    -fvisibility=hidden -fvisibility-inlines-hidden -fstack-protector-strong
    -U_FORTIFY_SOURCE -D_FORTIFY_SOURCE=2
)
target_link_options(decent_usb_audio PRIVATE
    -Wl,--exclude-libs,ALL -Wl,-z,relro -Wl,-z,now -Wl,-z,noexecstack
)
