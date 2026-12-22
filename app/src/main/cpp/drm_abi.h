#pragma once
/* libdrm's structs as xf86drmMode.h and xf86drm.h lay them out, for the code that dlopens
 * libdrm.so.2 (present_clock_drm.cpp, linuxApp's drm_panel.c): images name the library
 * differently and builds need no libdrm headers. C and C++. libdrm allocates and fills these,
 * so a wrong type or a missing field reads other memory; drm_abi_test.cpp compares every
 * field here with the real headers. */
#include <stdint.h>

typedef struct {
    uint32_t clock;
    uint16_t hdisplay, hsync_start, hsync_end, htotal, hskew;
    uint16_t vdisplay, vsync_start, vsync_end, vtotal, vscan;
    uint32_t vrefresh;
    uint32_t flags;
    uint32_t type;
    char name[32];
} DrmModeInfo;

typedef struct {
    int count_fbs; uint32_t *fbs;
    int count_crtcs; uint32_t *crtcs;
    int count_connectors; uint32_t *connectors;
    int count_encoders; uint32_t *encoders;
    uint32_t min_width, max_width;
    uint32_t min_height, max_height;
} DrmResources;

typedef struct {
    uint32_t connector_id, encoder_id, connector_type, connector_type_id;
    uint32_t connection; /* an enum in libdrm; 1 = connected */
    uint32_t mmWidth, mmHeight;
    uint32_t subpixel; /* an enum in libdrm */
    int count_modes; DrmModeInfo *modes;
    int count_props; uint32_t *props; uint64_t *prop_values;
    int count_encoders; uint32_t *encoders;
} DrmConnector;

typedef struct {
    uint32_t encoder_id, encoder_type, crtc_id, possible_crtcs, possible_clones;
} DrmEncoder;

typedef struct {
    uint32_t crtc_id, buffer_id;
    uint32_t x, y, width, height;
    int mode_valid;
    DrmModeInfo mode;
    int gamma_size;
} DrmCrtc;

typedef struct {
    uint32_t count_props;
    uint32_t *props;
    uint64_t *prop_values;
} DrmObjectProperties;

/* The leading fields of drmModePropertyRes; only ever read through libdrm's pointer. */
typedef struct {
    uint32_t prop_id;
    uint32_t flags;
    char name[32];
} DrmPropertyHead;

/* drmVBlank: a union, the reply overwrites the request. */
typedef union {
    struct { uint32_t type; unsigned int sequence; unsigned long signal; } request;
    struct { uint32_t type; unsigned int sequence; long tval_sec; long tval_usec; } reply;
} DrmVblank;
