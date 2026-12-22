// drm_abi.h against the real libdrm headers: every field the code reads, at its offset and
// size. Compile-time only; built into present_clock_drm_test.
#include "drm_abi.h"
#include <cstddef>
#include <xf86drm.h>
#include <xf86drmMode.h>

#define SAME(Ours, ourField, Theirs, theirField)                                             \
    static_assert(offsetof(Ours, ourField) == offsetof(Theirs, theirField), #Ours "." #ourField); \
    static_assert(sizeof(((Ours*)nullptr)->ourField) == sizeof(((Theirs*)nullptr)->theirField), #Ours "." #ourField)

static_assert(sizeof(DrmModeInfo) == sizeof(drmModeModeInfo), "DrmModeInfo");
SAME(DrmModeInfo, clock, drmModeModeInfo, clock);
SAME(DrmModeInfo, hdisplay, drmModeModeInfo, hdisplay);
SAME(DrmModeInfo, htotal, drmModeModeInfo, htotal);
SAME(DrmModeInfo, vdisplay, drmModeModeInfo, vdisplay);
SAME(DrmModeInfo, vtotal, drmModeModeInfo, vtotal);
SAME(DrmModeInfo, vrefresh, drmModeModeInfo, vrefresh);
SAME(DrmModeInfo, name, drmModeModeInfo, name);

static_assert(sizeof(DrmResources) == sizeof(drmModeRes), "DrmResources");
SAME(DrmResources, count_crtcs, drmModeRes, count_crtcs);
SAME(DrmResources, crtcs, drmModeRes, crtcs);
SAME(DrmResources, count_connectors, drmModeRes, count_connectors);
SAME(DrmResources, connectors, drmModeRes, connectors);

static_assert(sizeof(DrmConnector) == sizeof(drmModeConnector), "DrmConnector");
SAME(DrmConnector, encoder_id, drmModeConnector, encoder_id);
SAME(DrmConnector, connector_type, drmModeConnector, connector_type);
SAME(DrmConnector, connector_type_id, drmModeConnector, connector_type_id);
SAME(DrmConnector, connection, drmModeConnector, connection);
SAME(DrmConnector, modes, drmModeConnector, modes);
static_assert(DRM_MODE_CONNECTED == 1, "connected");

static_assert(sizeof(DrmEncoder) == sizeof(drmModeEncoder), "DrmEncoder");
SAME(DrmEncoder, crtc_id, drmModeEncoder, crtc_id);

static_assert(sizeof(DrmCrtc) == sizeof(drmModeCrtc), "DrmCrtc");
SAME(DrmCrtc, width, drmModeCrtc, width);
SAME(DrmCrtc, height, drmModeCrtc, height);
SAME(DrmCrtc, mode_valid, drmModeCrtc, mode_valid);
SAME(DrmCrtc, mode, drmModeCrtc, mode);

static_assert(sizeof(DrmObjectProperties) == sizeof(drmModeObjectProperties), "DrmObjectProperties");
SAME(DrmObjectProperties, count_props, drmModeObjectProperties, count_props);
SAME(DrmObjectProperties, props, drmModeObjectProperties, props);
SAME(DrmObjectProperties, prop_values, drmModeObjectProperties, prop_values);
SAME(DrmPropertyHead, name, drmModePropertyRes, name);

static_assert(sizeof(DrmVblank) == sizeof(drmVBlank), "DrmVblank");
SAME(DrmVblank, request.type, drmVBlank, request.type);
SAME(DrmVblank, request.sequence, drmVBlank, request.sequence);
SAME(DrmVblank, reply.sequence, drmVBlank, reply.sequence);
SAME(DrmVblank, reply.tval_sec, drmVBlank, reply.tval_sec);
SAME(DrmVblank, reply.tval_usec, drmVBlank, reply.tval_usec);
static_assert(DRM_VBLANK_RELATIVE == 1, "relative");
