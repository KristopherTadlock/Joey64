# The Linux host build (docs/linux/design/02-host-linux-build.md section 1): the same 22 sources
# as Android plus four Linux files, linked against the system SDL2/EGL/GLES/zlib. Vulkan is
# headers only (VK_NO_PROTOTYPES; libvulkan.so.1 is dlopen'ed). Included from CMakeLists.txt's
# else() branch; joey64_linux_link() is called at the end, once the vendored targets exist.
option(JOEY64_HOST_TESTS "Build the host tests (devtools/hosttest) into CTest" OFF)
if(JOEY64_HOST_TESTS)
    enable_testing()
endif()
set(JOEY64_GLIBC_BASELINE "2.31" CACHE STRING "glibc baseline for check-elf (design open question 3)")
option(JOEY64_HOST_TEST_HOOKS "Test-only JNI entry (HostTestHooks.offscreenSurface); OFF in release" OFF)

add_library(joey64host SHARED
    libretro_host.cpp
    egl_context.cpp
    ui_layer.cpp
    present_clock_drm.cpp
    sdl_window_linux.cpp
    ui_layer_jni.cpp
    audio_out.cpp
    play_effect.cpp
    perf_hint.cpp
    gpu_clock_pin.cpp
    gpu_counters.cpp
    thermal.cpp
    thermal_zones.cpp
    joeylog.cpp
    vk_context.cpp
    vk_post.cpp
    vk_look.cpp
    vk_ui.cpp
    libra.cpp
    libra_egl_linux.cpp
    host_events.cpp
    rewind_test.cpp
    rewind.cpp
    state_ring.cpp
    achievements.cpp
    netplay_server.cpp
    upnp.cpp
    texpack_build.cpp
    hitch_monitor.cpp
    vru.cpp
    host_window_linux.cpp
    audio_out_sdl.cpp
    mic_in_sdl.cpp
    host_platform_linux.cpp
    host_glibc_compat.cpp)
# perf_hint/gpu_clock_pin/gpu_counters build unchanged: their dlopen("libandroid.so") or
# open("/dev/kgsl-3d0") fails on Linux and each already does nothing then. Thermal reads the
# kernel zones on Linux (item 13 section 6, thermal_zones.cpp).

# JNI headers from the build JDK (headers only, no libjvm link).
if(NOT JOEY64_JNI_INCLUDE)
    if(DEFINED ENV{JAVA_HOME} AND EXISTS "$ENV{JAVA_HOME}/include/jni.h")
        set(JOEY64_JNI_INCLUDE "$ENV{JAVA_HOME}/include")
    else()
        message(FATAL_ERROR "Set JOEY64_JNI_INCLUDE or JAVA_HOME (the build JDK's include dir)")
    endif()
endif()

# Dependency prefixes for a sysroot or a dev prefix without system -dev packages:
# JOEY64_SDL2_PREFIX / JOEY64_VULKAN_HEADERS (include dir holding vulkan/vulkan.h).
find_package(Threads REQUIRED)
find_package(ZLIB REQUIRED)
find_path(JOEY64_SDL2_INCLUDE SDL2/SDL.h HINTS ${JOEY64_SDL2_PREFIX} $ENV{JOEY64_SDL2_PREFIX}
          PATH_SUFFIXES include)
set(CMAKE_FIND_LIBRARY_SUFFIXES .so .so.0)   # shared only: a static SDL2 cannot link into the host .so
find_library(JOEY64_SDL2_LIB NAMES SDL2 SDL2-2.0 HINTS ${JOEY64_SDL2_PREFIX} $ENV{JOEY64_SDL2_PREFIX}
             PATH_SUFFIXES lib lib/x86_64-linux-gnu lib/aarch64-linux-gnu)
find_path(JOEY64_VK_INCLUDE vulkan/vulkan.h HINTS ${JOEY64_VULKAN_HEADERS} $ENV{JOEY64_VULKAN_HEADERS}
          PATH_SUFFIXES include)
find_library(JOEY64_EGL_LIB NAMES EGL HINTS ${JOEY64_SDL2_PREFIX} $ENV{JOEY64_SDL2_PREFIX}
             PATH_SUFFIXES lib lib/x86_64-linux-gnu lib/aarch64-linux-gnu)
find_library(JOEY64_GLES_LIB NAMES GLESv2 HINTS ${JOEY64_SDL2_PREFIX} $ENV{JOEY64_SDL2_PREFIX}
             PATH_SUFFIXES lib lib/x86_64-linux-gnu lib/aarch64-linux-gnu)
foreach(v JOEY64_SDL2_INCLUDE JOEY64_SDL2_LIB JOEY64_VK_INCLUDE JOEY64_EGL_LIB JOEY64_GLES_LIB)
    if(NOT ${v})
        message(FATAL_ERROR "${v} not found: install libsdl2-dev libegl-dev libgles-dev and the "
                            "Vulkan headers, or point JOEY64_SDL2_PREFIX / JOEY64_VULKAN_HEADERS at a sysroot")
    endif()
endforeach()

target_include_directories(joey64host PRIVATE
    ${JOEY64_JNI_INCLUDE} ${JOEY64_JNI_INCLUDE}/linux ${JOEY64_SDL2_INCLUDE}
    ${JOEY64_SDL2_INCLUDE}/SDL2
    ${JOEY64_SDL2_INCLUDE}/${CMAKE_LIBRARY_ARCHITECTURE} ${JOEY64_VK_INCLUDE}
    # EGL/GLES headers beside SDL2's in a dev prefix/sysroot (system -dev packages: /usr/include).
    ${JOEY64_SDL2_PREFIX}/include $ENV{JOEY64_SDL2_PREFIX}/include)
target_compile_features(joey64host PRIVATE cxx_std_17)
target_compile_options(joey64host PRIVATE -fPIC)
# Mesa's EGL headers otherwise pull in X11 types for EGLNativeDisplayType; the host never
# names an X display (GBM/surfaceless/default only).
target_compile_definitions(joey64host PRIVATE EGL_NO_X11)
if(JOEY64_HOST_TEST_HOOKS)
    target_compile_definitions(joey64host PRIVATE JOEY64_HOST_TEST_HOOKS)
endif()
# The only C/C++ runtime assumed from the system is glibc (port design 7.7); $ORIGIN RUNPATH so
# dlopen finds librashader/libvosk beside the host.
target_link_options(joey64host PRIVATE -static-libstdc++ -static-libgcc
                    -Wl,--no-undefined -Wl,-rpath,$ORIGIN -Wl,--enable-new-dtags)

function(joey64_linux_link)
    # The vendored static libraries go into a shared object here (on Android the NDK builds PIC).
    set_target_properties(rcheevos miniupnpc natpmp PROPERTIES POSITION_INDEPENDENT_CODE ON)
    target_link_libraries(joey64host PRIVATE Threads::Threads ${CMAKE_DL_LIBS}
        ${JOEY64_SDL2_LIB} ${JOEY64_EGL_LIB} ${JOEY64_GLES_LIB} ZLIB::ZLIB
        rcheevos miniupnpc natpmp m)
    # 7z: same sources (its JNI headers come from the build JDK). pthread_once needs libpthread
    # on the 2.31 baseline (it moved into libc in 2.34), so Threads is the one link.
    target_link_libraries(joey64sevenz PRIVATE Threads::Threads)
    target_include_directories(joey64sevenz PRIVATE ${JOEY64_JNI_INCLUDE} ${JOEY64_JNI_INCLUDE}/linux)
    target_link_options(joey64sevenz PRIVATE -static-libgcc -Wl,--no-undefined -Wl,-rpath,$ORIGIN
                        -Wl,--enable-new-dtags)
    if(JOEY64_HOST_TESTS)
        add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../devtools/hosttest
                         ${CMAKE_BINARY_DIR}/hosttest)
    endif()
endfunction()
