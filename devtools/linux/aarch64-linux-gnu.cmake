# Cross toolchain for the aarch64 Linux host (design 02 section 2): clang against the pinned
# sysroot make-sysroot.sh unpacks (its glibc is the baseline; static libstdc++/libgcc are the
# sysroot's own, built for that glibc). A distro cross GCC cannot do this: it searches its own
# newer glibc headers and libraries before the sysroot's. JOEY64_SYSROOT points at the sysroot;
# JOEY64_CROSS_PREFIX overrides the compiler prefix (e.g. Arm's aarch64-none-linux-gnu-, whose
# toolchain is relocatable and needs no clang flags).
set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR aarch64)
if(DEFINED ENV{JOEY64_SYSROOT})
    set(CMAKE_SYSROOT "$ENV{JOEY64_SYSROOT}")
    set(CMAKE_FIND_ROOT_PATH "$ENV{JOEY64_SYSROOT}")
endif()
if(DEFINED ENV{JOEY64_CROSS_PREFIX})
    set(CMAKE_C_COMPILER "$ENV{JOEY64_CROSS_PREFIX}gcc")
    set(CMAKE_CXX_COMPILER "$ENV{JOEY64_CROSS_PREFIX}g++")
else()
    set(CMAKE_C_COMPILER clang)
    set(CMAKE_CXX_COMPILER clang++)
    set(_joey64_flags "--target=aarch64-linux-gnu")
    if(DEFINED ENV{JOEY64_SYSROOT})
        string(APPEND _joey64_flags " --gcc-toolchain=$ENV{JOEY64_SYSROOT}/usr")
    endif()
    set(CMAKE_C_FLAGS_INIT "${_joey64_flags}")
    set(CMAKE_CXX_FLAGS_INIT "${_joey64_flags}")
    set(CMAKE_EXE_LINKER_FLAGS_INIT "${_joey64_flags} -fuse-ld=lld")
    set(CMAKE_SHARED_LINKER_FLAGS_INIT "${_joey64_flags} -fuse-ld=lld")
endif()
# The handheld build must see SDL's KMSDRM window info (DRM fd: present clock, panel rotation,
# connector name). Old headers used to compile it out silently; now they stop the build.
string(APPEND CMAKE_C_FLAGS_INIT " -DJOEY64_REQUIRE_KMSDRM")
string(APPEND CMAKE_CXX_FLAGS_INIT " -DJOEY64_REQUIRE_KMSDRM")
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_PACKAGE ONLY)
set(CMAKE_LIBRARY_ARCHITECTURE aarch64-linux-gnu)
