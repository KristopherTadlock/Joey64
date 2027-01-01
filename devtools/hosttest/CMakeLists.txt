# Host tests (design 02 section 10), added by linux.cmake when JOEY64_HOST_TESTS=ON.
# Run: devtools/linux/build-host.sh native  (ctest in build/linux-<arch>/host)
set(CPP ${CMAKE_CURRENT_SOURCE_DIR}/../../app/src/main/cpp)
set(DEV ${CMAKE_CURRENT_SOURCE_DIR}/..)

add_executable(pace_lead_test ${DEV}/pace_lead_test.cpp)
target_include_directories(pace_lead_test PRIVATE ${CPP})
add_test(NAME pace_lead_test COMMAND pace_lead_test)

add_executable(present_time_test ${DEV}/present_time_test.cpp)
target_include_directories(present_time_test PRIVATE ${CPP})
add_test(NAME present_time_test COMMAND present_time_test)

add_executable(save_writer_test ${DEV}/save_writer_test.cpp)
target_include_directories(save_writer_test PRIVATE ${CPP})
target_link_libraries(save_writer_test PRIVATE Threads::Threads)
add_test(NAME save_writer_test COMMAND save_writer_test ${CMAKE_CURRENT_BINARY_DIR})

add_executable(utf16_test ${DEV}/utf16_test.cpp)
target_include_directories(utf16_test PRIVATE ${CPP})
add_test(NAME utf16_test COMMAND utf16_test)

find_package(Python3 COMPONENTS Interpreter)
if(Python3_Interpreter_FOUND)
    add_test(NAME save_host_test COMMAND ${Python3_EXECUTABLE} ${DEV}/save_host_test.py)
    set(JNI_HOOKS_ARG "")
    if(JOEY64_HOST_TEST_HOOKS)
        set(JNI_HOOKS_ARG --test-hooks)
    endif()
    add_test(NAME jni_symbols_test
             COMMAND ${Python3_EXECUTABLE} ${DEV}/jni_symbols_test.py
                     --linux-host $<TARGET_FILE:joey64host> --linux-sevenz $<TARGET_FILE:joey64sevenz>
                     ${JNI_HOOKS_ARG})
    add_test(NAME check_elf
             COMMAND ${Python3_EXECUTABLE} ${DEV}/linux/check-elf.py
                     --baseline ${JOEY64_GLIBC_BASELINE}
                     $<TARGET_FILE:joey64host> $<TARGET_FILE:joey64sevenz>)
endif()

add_executable(rewind_test_main rewind_test_main.cpp ${CPP}/rewind.cpp ${CPP}/rewind_test.cpp ${CPP}/joeylog.cpp)
target_include_directories(rewind_test_main PRIVATE ${CPP})
target_link_libraries(rewind_test_main PRIVATE ZLIB::ZLIB Threads::Threads)
add_test(NAME rewind_test_main COMMAND rewind_test_main)

add_executable(joeylog_test joeylog_test.cpp ${CPP}/joeylog.cpp)
target_include_directories(joeylog_test PRIVATE ${CPP})
add_test(NAME joeylog_test COMMAND joeylog_test)

# AudioOut over a fake backend (the test provides makeAudioBackend; no SDL file).
add_executable(audio_out_test audio_out_test.cpp ${CPP}/audio_out.cpp ${CPP}/play_effect.cpp ${CPP}/joeylog.cpp ${CPP}/hitch_monitor.cpp)
target_include_directories(audio_out_test PRIVATE ${CPP} ${JOEY64_SDL2_INCLUDE}
                           ${JOEY64_SDL2_INCLUDE}/SDL2
                           ${JOEY64_SDL2_INCLUDE}/${CMAKE_LIBRARY_ARCHITECTURE})
target_link_libraries(audio_out_test PRIVATE ${JOEY64_SDL2_LIB} Threads::Threads ${CMAKE_DL_LIBS})
add_test(NAME audio_out_test COMMAND audio_out_test)

add_executable(audio_sdl_test audio_sdl_test.cpp ${CPP}/audio_out.cpp ${CPP}/play_effect.cpp ${CPP}/audio_out_sdl.cpp
               ${CPP}/joeylog.cpp ${CPP}/hitch_monitor.cpp)
target_include_directories(audio_sdl_test PRIVATE ${CPP} ${JOEY64_SDL2_INCLUDE}
                           ${JOEY64_SDL2_INCLUDE}/SDL2
                           ${JOEY64_SDL2_INCLUDE}/${CMAKE_LIBRARY_ARCHITECTURE})
target_link_libraries(audio_sdl_test PRIVATE ${JOEY64_SDL2_LIB} Threads::Threads ${CMAKE_DL_LIBS})
add_test(NAME audio_sdl_test COMMAND audio_sdl_test)
set_tests_properties(audio_sdl_test PROPERTIES ENVIRONMENT
    "SDL_AUDIODRIVER=disk;SDL_DISKAUDIOFILE=${CMAKE_CURRENT_BINARY_DIR}/audio_sdl_test.raw")

add_executable(mic_sdl_test mic_sdl_test.cpp ${CPP}/mic_in_sdl.cpp ${CPP}/joeylog.cpp)
target_include_directories(mic_sdl_test PRIVATE ${CPP} ${JOEY64_SDL2_INCLUDE}
                           ${JOEY64_SDL2_INCLUDE}/${CMAKE_LIBRARY_ARCHITECTURE})
target_link_libraries(mic_sdl_test PRIVATE ${JOEY64_SDL2_LIB} Threads::Threads)
add_test(NAME mic_sdl_test COMMAND mic_sdl_test)
set_tests_properties(mic_sdl_test PROPERTIES ENVIRONMENT "SDL_AUDIODRIVER=disk")

# The fake libretro core for headless tests (items 3 and 9 reuse it).
add_library(joey64_fakecore SHARED fakecore/fake_core.c)
target_include_directories(joey64_fakecore PRIVATE ${CPP})
target_link_libraries(joey64_fakecore PRIVATE ${JOEY64_GLES_LIB} m Threads::Threads)

# UI layer (design 03 section 4) + present-clock/rotation helpers.
add_executable(ui_layer_test ${DEV}/ui_layer_test.cpp ${CPP}/ui_layer.cpp)
target_include_directories(ui_layer_test PRIVATE ${CPP})
target_link_libraries(ui_layer_test PRIVATE Threads::Threads)
add_test(NAME ui_layer_test COMMAND ui_layer_test)

# The picture straight to the window against the passes it stands for (EGL's software renderer).
add_executable(picture_direct_test picture_direct_test.cpp ${CPP}/egl_context.cpp ${CPP}/ui_layer.cpp ${CPP}/joeylog.cpp
               ${CPP}/host_window_linux.cpp ${CPP}/libra.cpp ${CPP}/libra_egl_linux.cpp ${CPP}/host_events.cpp)
target_include_directories(picture_direct_test PRIVATE ${CPP} ${JOEY64_VK_INCLUDE} ${JOEY64_SDL2_PREFIX}/include
                           $ENV{JOEY64_SDL2_PREFIX}/include)
target_compile_definitions(picture_direct_test PRIVATE EGL_NO_X11)
target_link_libraries(picture_direct_test PRIVATE ${JOEY64_EGL_LIB} ${JOEY64_GLES_LIB} Threads::Threads ${CMAKE_DL_LIBS})
add_test(NAME picture_direct_test COMMAND picture_direct_test)
set_tests_properties(picture_direct_test PROPERTIES SKIP_RETURN_CODE 77)

# Item 12 section 2: unlock-sound decoders + mix (fixtures: 0.25 s sine).
add_executable(play_effect_test play_effect_test.cpp ${CPP}/play_effect.cpp)
target_include_directories(play_effect_test PRIVATE ${CPP} ${JOEY64_SDL2_INCLUDE}
                           ${JOEY64_SDL2_INCLUDE}/SDL2
                           ${JOEY64_SDL2_INCLUDE}/${CMAKE_LIBRARY_ARCHITECTURE})
target_link_libraries(play_effect_test PRIVATE ${JOEY64_SDL2_LIB} Threads::Threads ${CMAKE_DL_LIBS} m)
add_test(NAME play_effect_test COMMAND play_effect_test
         ${CMAKE_CURRENT_SOURCE_DIR}/fixtures
         ${CMAKE_CURRENT_SOURCE_DIR}/../../app/src/main/res/raw/unlock_chime.wav)
set_tests_properties(play_effect_test PROPERTIES ENVIRONMENT "SDL_AUDIODRIVER=dummy")

# Item 13 section 6: thermal zones -> status mapping.
add_executable(thermal_zones_test thermal_zones_test.cpp ${CPP}/thermal_zones.cpp)
target_include_directories(thermal_zones_test PRIVATE ${CPP})
add_test(NAME thermal_zones_test COMMAND thermal_zones_test)

# The DRM present clock against a fake libdrm.so.2 built from the real libdrm headers, and
# drm_abi.h's structs against the same headers (libdrm-dev; CI installs it).
find_path(LIBDRM_INCLUDE libdrm/drm.h)
if(LIBDRM_INCLUDE)
    add_library(fake_drm SHARED ${DEV}/../linuxApp/src/test/cpp/fake_libdrm.c)
    target_include_directories(fake_drm PRIVATE ${LIBDRM_INCLUDE} ${LIBDRM_INCLUDE}/libdrm)
    set_target_properties(fake_drm PROPERTIES OUTPUT_NAME drm VERSION 2.0.0 SOVERSION 2
        LIBRARY_OUTPUT_DIRECTORY ${CMAKE_CURRENT_BINARY_DIR}/fake-drm)
    add_executable(present_clock_drm_test present_clock_drm_test.cpp drm_abi_test.cpp
                   ${CPP}/present_clock_drm.cpp ${CPP}/joeylog.cpp)
    target_include_directories(present_clock_drm_test PRIVATE ${CPP} ${LIBDRM_INCLUDE}
                               ${LIBDRM_INCLUDE}/libdrm)
    target_link_libraries(present_clock_drm_test PRIVATE Threads::Threads ${CMAKE_DL_LIBS})
    add_test(NAME present_clock_drm_test COMMAND present_clock_drm_test)
    set_tests_properties(present_clock_drm_test PROPERTIES
        ENVIRONMENT "LD_LIBRARY_PATH=${CMAKE_CURRENT_BINARY_DIR}/fake-drm")
endif()
