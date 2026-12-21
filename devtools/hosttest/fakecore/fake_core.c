/* A fake libretro core for headless host tests (design 02 section 10; reused by items 3 and 9).
 * GLES3 by default (Vulkan with FAKECORE_HW=vulkan): clears the host framebuffer to a colour from
 * the frame number, sends a 440 Hz sine at 44100 Hz, polls input into save RAM, serializes a
 * 64 KB state with a frame counter. Accepts any file as its game.
 * FAKECORE_STALL_MS holds each frame; FAKECORE_THREAD=1 starts a worker thread from retro_run. */
#include "libretro.h"
#include <GLES3/gl3.h>
#include <math.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

static retro_environment_t g_env;
static retro_video_refresh_t g_video;
static retro_audio_sample_batch_t g_audioBatch;
static retro_input_poll_t g_poll;
static retro_input_state_t g_state;
static struct retro_hw_render_callback g_hw;
static uint64_t g_frame;
static uint8_t g_sram[2048];
static int g_vulkan;

static void contextReset(void) {}
static void contextDestroy(void) {}

void retro_set_environment(retro_environment_t cb) { g_env = cb; }
void retro_set_video_refresh(retro_video_refresh_t cb) { g_video = cb; }
void retro_set_audio_sample(retro_audio_sample_t cb) { (void)cb; }
void retro_set_audio_sample_batch(retro_audio_sample_batch_t cb) { g_audioBatch = cb; }
void retro_set_input_poll(retro_input_poll_t cb) { g_poll = cb; }
void retro_set_input_state(retro_input_state_t cb) { g_state = cb; }
void retro_set_controller_port_device(unsigned port, unsigned device) { (void)port; (void)device; }
void retro_init(void) {}
void retro_deinit(void) {}
unsigned retro_api_version(void) { return RETRO_API_VERSION; }
void retro_get_system_info(struct retro_system_info* info) {
    memset(info, 0, sizeof *info);
    info->library_name = "joey64-fakecore";
    info->library_version = "1";
    info->valid_extensions = "bin|z64|n64|v64";
    info->need_fullpath = false;
    info->block_extract = false;
}
void retro_get_system_av_info(struct retro_system_av_info* info) {
    memset(info, 0, sizeof *info);
    info->geometry.base_width = 320;
    info->geometry.base_height = 240;
    info->geometry.max_width = 320;
    info->geometry.max_height = 240;
    info->geometry.aspect_ratio = 4.0f / 3.0f;
    info->timing.fps = 60.0;
    info->timing.sample_rate = 44100.0;
}
bool retro_load_game(const struct retro_game_info* game) {
    (void)game;   /* any file */
    const char* hw = getenv("FAKECORE_HW");
    g_vulkan = hw && !strcmp(hw, "vulkan");
    memset(&g_hw, 0, sizeof g_hw);
    g_hw.context_type = g_vulkan ? RETRO_HW_CONTEXT_VULKAN : RETRO_HW_CONTEXT_OPENGLES3;
    g_hw.context_reset = contextReset;
    g_hw.context_destroy = contextDestroy;
    g_hw.bottom_left_origin = true;
    if (!g_env(RETRO_ENVIRONMENT_SET_HW_RENDER, &g_hw)) return false;
    enum retro_pixel_format fmt = RETRO_PIXEL_FORMAT_XRGB8888;
    g_env(RETRO_ENVIRONMENT_SET_PIXEL_FORMAT, &fmt);
    g_frame = 0;
    memset(g_sram, 0, sizeof g_sram);
    memcpy(g_sram, "FAKECORE", 8);
    return true;
}
bool retro_load_game_special(unsigned type, const struct retro_game_info* info, size_t num) {
    (void)type; (void)info; (void)num;
    return false;
}
void retro_unload_game(void) {}
void retro_reset(void) { g_frame = 0; }

static void* worker(void* arg) { (void)arg; struct timespec ts = {0, 50000000}; nanosleep(&ts, NULL); return NULL; }

void retro_run(void) {
    const char* stall = getenv("FAKECORE_STALL_MS");
    if (stall && atoi(stall) > 0) usleep((useconds_t)atoi(stall) * 1000);
    if (getenv("FAKECORE_THREAD") && g_frame == 0) {
        pthread_t th;
        if (pthread_create(&th, NULL, worker, NULL) == 0) pthread_detach(th);
    }
    g_poll();
    uint32_t mask = 0;
    for (unsigned id = 0; id < 16; id++)
        if (g_state(0, RETRO_DEVICE_JOYPAD, 0, id)) mask |= 1u << id;
    memcpy(g_sram + 8, &mask, 4);
    memcpy(g_sram + 12, &g_frame, 8);
    if (!g_vulkan && g_hw.get_current_framebuffer) {
        glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)g_hw.get_current_framebuffer());
        glViewport(0, 0, 320, 240);
        /* A colour from the frame number: red cycles, green fixed, blue inverse. */
        float r = (float)(g_frame & 0xff) / 255.0f;
        glClearColor(r, 0.5f, 1.0f - r, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    g_video(RETRO_HW_FRAME_BUFFER_VALID, 320, 240, 0);
    int16_t buf[735 * 2];
    for (int i = 0; i < 735; i++) {
        double t = ((double)g_frame * 735 + i) / 44100.0;
        int16_t s = (int16_t)(sin(2 * 3.14159265358979 * 440 * t) * 8000);
        buf[i * 2] = s;
        buf[i * 2 + 1] = s;
    }
    g_audioBatch(buf, 735);
    g_frame++;
}
size_t retro_serialize_size(void) { return 65536; }
bool retro_serialize(void* data, size_t size) {
    if (size < 65536) return false;
    memset(data, 0, size);
    memcpy(data, "FAKESTATE", 9);
    memcpy((uint8_t*)data + 16, &g_frame, 8);
    return true;
}
bool retro_unserialize(const void* data, size_t size) {
    if (size < 24 || memcmp(data, "FAKESTATE", 9)) return false;
    memcpy(&g_frame, (const uint8_t*)data + 16, 8);
    return true;
}
void retro_cheat_reset(void) {}
void retro_cheat_set(unsigned index, bool enabled, const char* code) { (void)index; (void)enabled; (void)code; }
void* retro_get_memory_data(unsigned id) { return id == RETRO_MEMORY_SAVE_RAM ? g_sram : NULL; }
size_t retro_get_memory_size(unsigned id) { return id == RETRO_MEMORY_SAVE_RAM ? sizeof g_sram : 0; }
