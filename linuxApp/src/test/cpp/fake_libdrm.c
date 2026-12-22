/* A libdrm.so.2 for tests, built against the real libdrm headers, so the code under test meets
 * libdrm's true struct layouts. One device (fd 42): an unconnected HDMI-A-1, a connected
 * DSI-1 with a "panel orientation" property on a 480x640 mode, 60 Hz-ish. Environment:
 *   FAKE_DRM_ORIENTATION  the property's value (unset: the property is absent)
 *   FAKE_DRM_HDMI=1       HDMI-A-1 is connected too, at 1920x1080
 *   FAKE_DRM_NO_SEQUENCE=1  drmCrtcGetSequence fails, as on old kernels */
#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <xf86drm.h>
#include <xf86drmMode.h>

enum { FD = 42, HDMI = 31, DSI = 32, ENC_HDMI = 41, ENC_DSI = 43, CRTC_HDMI = 51, CRTC_DSI = 52,
       FB = 61, PROP_DPMS = 71, PROP_ORIENTATION = 72 };

static int set(const char *name) { const char *v = getenv(name); return v && *v == '1'; }

static uint32_t *ids(int count, const uint32_t *from) {
    uint32_t *to = malloc(sizeof(uint32_t) * (size_t)count);
    memcpy(to, from, sizeof(uint32_t) * (size_t)count);
    return to;
}

drmModeResPtr drmModeGetResources(int fd) {
    if (fd != FD) return NULL;
    static const uint32_t fbs[] = { FB }, crtcs[] = { CRTC_HDMI, CRTC_DSI },
                          conns[] = { HDMI, DSI }, encs[] = { ENC_HDMI, ENC_DSI };
    drmModeResPtr r = calloc(1, sizeof *r);
    r->count_fbs = 1; r->fbs = ids(1, fbs);
    r->count_crtcs = 2; r->crtcs = ids(2, crtcs);
    r->count_connectors = 2; r->connectors = ids(2, conns);
    r->count_encoders = 2; r->encoders = ids(2, encs);
    r->max_width = r->max_height = 4096;
    return r;
}

void drmModeFreeResources(drmModeResPtr r) {
    free(r->fbs); free(r->crtcs); free(r->connectors); free(r->encoders); free(r);
}

drmModeConnectorPtr drmModeGetConnector(int fd, uint32_t id) {
    if (fd != FD || (id != HDMI && id != DSI)) return NULL;
    drmModeConnectorPtr c = calloc(1, sizeof *c);
    c->connector_id = id;
    c->connector_type = id == HDMI ? DRM_MODE_CONNECTOR_HDMIA : DRM_MODE_CONNECTOR_DSI;
    c->connector_type_id = 1;
    int on = id == DSI || set("FAKE_DRM_HDMI");
    c->connection = on ? DRM_MODE_CONNECTED : DRM_MODE_DISCONNECTED;
    c->encoder_id = !on ? 0 : id == HDMI ? ENC_HDMI : ENC_DSI;
    return c;
}

void drmModeFreeConnector(drmModeConnectorPtr c) { free(c); }

drmModeEncoderPtr drmModeGetEncoder(int fd, uint32_t id) {
    if (fd != FD || (id != ENC_HDMI && id != ENC_DSI)) return NULL;
    drmModeEncoderPtr e = calloc(1, sizeof *e);
    e->encoder_id = id;
    e->crtc_id = id == ENC_HDMI ? CRTC_HDMI : CRTC_DSI;
    return e;
}

void drmModeFreeEncoder(drmModeEncoderPtr e) { free(e); }

drmModeCrtcPtr drmModeGetCrtc(int fd, uint32_t id) {
    if (fd != FD || (id != CRTC_HDMI && id != CRTC_DSI)) return NULL;
    drmModeCrtcPtr c = calloc(1, sizeof *c);
    c->crtc_id = id;
    c->mode_valid = 1;
    if (id == CRTC_HDMI) {
        c->width = 1920; c->height = 1080;
        c->mode.clock = 148500; c->mode.htotal = 2200; c->mode.vtotal = 1125;
    } else {
        c->width = 480; c->height = 640;
        c->mode.clock = 25000; c->mode.htotal = 600; c->mode.vtotal = 700;
    }
    c->mode.hdisplay = (uint16_t)c->width; c->mode.vdisplay = (uint16_t)c->height;
    return c;
}

void drmModeFreeCrtc(drmModeCrtcPtr c) { free(c); }

drmModeObjectPropertiesPtr drmModeObjectGetProperties(int fd, uint32_t id, uint32_t type) {
    if (fd != FD || type != DRM_MODE_OBJECT_CONNECTOR || (id != HDMI && id != DSI)) return NULL;
    const char *orientation = getenv("FAKE_DRM_ORIENTATION");
    int turned = id == DSI && orientation;
    static const uint32_t names[] = { PROP_DPMS, PROP_ORIENTATION };
    drmModeObjectPropertiesPtr p = calloc(1, sizeof *p);
    p->count_props = turned ? 2 : 1;
    p->props = ids(2, names);
    p->prop_values = calloc(2, sizeof(uint64_t));
    p->prop_values[0] = 3; /* DPMS off: not to be taken for an orientation */
    if (turned) p->prop_values[1] = (uint64_t)atoi(orientation);
    return p;
}

void drmModeFreeObjectProperties(drmModeObjectPropertiesPtr p) {
    free(p->props); free(p->prop_values); free(p);
}

drmModePropertyPtr drmModeGetProperty(int fd, uint32_t id) {
    if (fd != FD) return NULL;
    drmModePropertyPtr p = calloc(1, sizeof *p);
    p->prop_id = id;
    p->flags = DRM_MODE_PROP_ENUM;
    strcpy(p->name, id == PROP_ORIENTATION ? "panel orientation" : "DPMS");
    return p;
}

void drmModeFreeProperty(drmModePropertyPtr p) { free(p); }

int drmCrtcGetSequence(int fd, uint32_t crtc, uint64_t *sequence, uint64_t *ns) {
    if (fd != FD || set("FAKE_DRM_NO_SEQUENCE")) return -EINVAL;
    *sequence = crtc == CRTC_DSI ? 1000 : 2000;
    *ns = 5000000123ull;
    return 0;
}

int drmWaitVBlank(int fd, drmVBlankPtr vbl) {
    if (fd != FD || vbl->request.type != DRM_VBLANK_RELATIVE || vbl->request.sequence != 0)
        return -EINVAL;
    vbl->reply.sequence = 77;
    vbl->reply.tval_sec = 6;
    vbl->reply.tval_usec = 250;
    return 0;
}

int drmIsMaster(int fd) { return fd == FD; }
