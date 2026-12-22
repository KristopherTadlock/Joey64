# libjoey64shell.so + bin/joey64 (design section 1).
# Host build: SDL2_PREFIX at a host SDL2 dev prefix (or system SDL2).
# Cross build: -DCMAKE_TOOLCHAIN_FILE=<aarch64 toolchain> with a sysroot
# holding SDL2/libdrm/EGL headers and libraries; SDL2_PREFIX at the sysroot.
# See linuxApp/README.md.
cmake_minimum_required(VERSION 3.22)
project(joey64shell C)

set(CMAKE_C_STANDARD 11)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()
add_compile_options(-Wall -Wextra -Wno-unused-parameter)

if(NOT DEFINED JOEY64_NATIVE_OUT)
  set(JOEY64_NATIVE_OUT ${CMAKE_BINARY_DIR}/out)
endif()

# JNI headers from the JDK that will run the shell (headers are arch-free).
if(DEFINED ENV{JAVA_HOME} AND NOT JAVA_HOME)
  set(JAVA_HOME $ENV{JAVA_HOME})
endif()
if(NOT JAVA_HOME)
  message(FATAL_ERROR "JAVA_HOME not set: point it at a JDK 17+ for jni.h")
endif()

# SDL2: prefix layout (<prefix>/include/SDL2, <prefix>/lib) or pkg-config.
if(SDL2_PREFIX)
  set(SDL2_INCLUDE_DIRS ${SDL2_PREFIX}/include ${SDL2_PREFIX}/include/SDL2
      ${SDL2_PREFIX}/include/${CMAKE_LIBRARY_ARCHITECTURE})
  # Shared only: a static SDL2 cannot link into the shell .so, and an
  # extracted dev package's libSDL2.so symlink may dangle while the
  # versioned runtime library (same ABI) is present.
  set(CMAKE_FIND_LIBRARY_SUFFIXES .so .so.0)
  find_library(SDL2_LIBRARY NAMES SDL2 SDL2-2.0 SDL2-2.0.so.0
      PATHS ${SDL2_PREFIX}/lib ${SDL2_PREFIX}/lib/${CMAKE_LIBRARY_ARCHITECTURE}
            /usr/lib/${CMAKE_LIBRARY_ARCHITECTURE} /usr/lib
      NO_DEFAULT_PATH)
else()
  find_package(PkgConfig REQUIRED)
  pkg_check_modules(SDL2 REQUIRED sdl2)
  set(SDL2_INCLUDE_DIRS ${SDL2_INCLUDE_DIRS})
  set(SDL2_LIBRARY ${SDL2_LIBRARIES})
endif()
if(NOT SDL2_LIBRARY)
  message(FATAL_ERROR "SDL2 library not found (set SDL2_PREFIX)")
endif()
message(STATUS "SDL2 includes: ${SDL2_INCLUDE_DIRS}")
message(STATUS "SDL2 library: ${SDL2_LIBRARY}")

# drm_abi.h, shared with the host's DRM present clock.
set(JOEY64_HOST_CPP ${CMAKE_CURRENT_SOURCE_DIR}/../../../../app/src/main/cpp)
add_library(joey64shell SHARED shell_jni.c evdev_input.c drm_panel.c)
target_include_directories(joey64shell PRIVATE ${JOEY64_HOST_CPP}
    ${JAVA_HOME}/include ${JAVA_HOME}/include/linux ${SDL2_INCLUDE_DIRS})
target_link_libraries(joey64shell PRIVATE ${SDL2_LIBRARY} dl)
set_target_properties(joey64shell PROPERTIES
    OUTPUT_NAME joey64shell
    LIBRARY_OUTPUT_DIRECTORY ${JOEY64_NATIVE_OUT})

# Stub libGL/libX11/libfontconfig for GLES-only images: Skiko's hard
# DT_NEEDED on them would stop it loading at all (design section 3).
# SONAMEs must match the real libraries; the supervisor only puts
# stubs/ on the library path when the system library is missing.
foreach(stub gl:GL:1 x11:X11:6 fontconfig:fontconfig:1)
  string(REPLACE ":" ";" parts ${stub})
  list(GET parts 0 src)
  list(GET parts 1 libname)
  list(GET parts 2 soversion)
  add_library(stub_${src} SHARED stubs/stub_${src}.c)
  target_link_libraries(stub_${src} PRIVATE dl)
  set_target_properties(stub_${src} PROPERTIES
      OUTPUT_NAME ${libname}
      VERSION ${soversion}.0.0
      SOVERSION ${soversion}
      LIBRARY_OUTPUT_DIRECTORY ${JOEY64_NATIVE_OUT}/stubs/${src})
endforeach()

add_executable(joey64 joey64_run.c)
target_link_libraries(joey64 PRIVATE dl)
set_target_properties(joey64 PROPERTIES
    RUNTIME_OUTPUT_DIRECTORY ${JOEY64_NATIVE_OUT})

enable_testing()
add_test(NAME joey64_run
    COMMAND sh ${CMAKE_CURRENT_SOURCE_DIR}/../../test/cpp/joey64_run_test.sh
            $<TARGET_FILE:joey64>)

# drm_panel.c against a fake libdrm.so.2 built from the real libdrm headers, so a wrong struct
# layout fails here and not on a turned panel. Host builds with libdrm-dev only.
if(NOT CMAKE_CROSSCOMPILING)
  find_path(LIBDRM_INCLUDE libdrm/drm.h)
endif()
if(LIBDRM_INCLUDE)
  set(TEST_CPP ${CMAKE_CURRENT_SOURCE_DIR}/../../test/cpp)
  add_library(fake_drm SHARED ${TEST_CPP}/fake_libdrm.c)
  target_include_directories(fake_drm PRIVATE ${LIBDRM_INCLUDE} ${LIBDRM_INCLUDE}/libdrm)
  set_target_properties(fake_drm PROPERTIES OUTPUT_NAME drm VERSION 2.0.0 SOVERSION 2
      LIBRARY_OUTPUT_DIRECTORY ${CMAKE_BINARY_DIR}/fake-drm)
  add_executable(drm_panel_test ${TEST_CPP}/drm_panel_test.c drm_panel.c)
  target_include_directories(drm_panel_test PRIVATE ${CMAKE_CURRENT_SOURCE_DIR} ${JOEY64_HOST_CPP})
  target_link_libraries(drm_panel_test PRIVATE dl)
  add_test(NAME drm_panel COMMAND drm_panel_test)
  set_tests_properties(drm_panel PROPERTIES
      ENVIRONMENT "LD_LIBRARY_PATH=${CMAKE_BINARY_DIR}/fake-drm")
endif()
