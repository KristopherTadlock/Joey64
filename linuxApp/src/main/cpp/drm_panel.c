/* See drm_panel.h. Queries only: nothing here sets a mode or consumes DRM events. */
#include "drm_panel.h"
#include "drm_abi.h"
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

int drm_panel_rotation(int fd) {
    if (fd < 0) return -1;
    void *drm = dlopen("libdrm.so.2", RTLD_NOW);
    if (!drm) return -1;
    DrmResources *(*get_resources)(int) = dlsym(drm, "drmModeGetResources");
    DrmObjectProperties *(*get_props)(int, uint32_t, uint32_t) =
        dlsym(drm, "drmModeObjectGetProperties");
    DrmPropertyHead *(*get_prop)(int, uint32_t) = dlsym(drm, "drmModeGetProperty");
    void (*free_resources)(DrmResources *) = dlsym(drm, "drmModeFreeResources");
    void (*free_props)(DrmObjectProperties *) = dlsym(drm, "drmModeFreeObjectProperties");
    void (*free_prop)(DrmPropertyHead *) = dlsym(drm, "drmModeFreeProperty");
    if (!get_resources || !get_props || !get_prop) { dlclose(drm); return -1; }

    int rotation = -1;
    DrmResources *res = get_resources(fd);
    if (res) {
        for (int c = 0; c < res->count_connectors && rotation < 0; c++) {
            DrmObjectProperties *props =
                get_props(fd, res->connectors[c], 0xc0c0c0c0 /* DRM_MODE_OBJECT_CONNECTOR */);
            if (!props) continue;
            for (uint32_t i = 0; i < props->count_props; i++) {
                DrmPropertyHead *prop = get_prop(fd, props->props[i]);
                if (prop && strcmp(prop->name, "panel orientation") == 0) {
                    /* Enum values: Normal, Upside Down, Left Side Up, Right Side Up. */
                    switch (props->prop_values[i]) {
                        case 0: rotation = 0; break;
                        case 1: rotation = 180; break;
                        case 2: rotation = 90; break;
                        case 3: rotation = 270; break;
                        default: break;
                    }
                }
                if (prop && free_prop) free_prop(prop);
                if (rotation >= 0) break;
            }
            if (free_props) free_props(props);
        }
        if (free_resources) free_resources(res);
    }
    dlclose(drm);
    return rotation;
}

int drm_display_connector(int fd, int width, int height, char *out, size_t size) {
    if (fd < 0) return 0;
    void *drm = dlopen("libdrm.so.2", RTLD_NOW);
    if (!drm) return 0;
    DrmResources *(*get_resources)(int) = dlsym(drm, "drmModeGetResources");
    DrmConnector *(*get_connector)(int, uint32_t) = dlsym(drm, "drmModeGetConnector");
    DrmEncoder *(*get_encoder)(int, uint32_t) = dlsym(drm, "drmModeGetEncoder");
    DrmCrtc *(*get_crtc)(int, uint32_t) = dlsym(drm, "drmModeGetCrtc");
    void (*free_resources)(DrmResources *) = dlsym(drm, "drmModeFreeResources");
    void (*free_connector)(DrmConnector *) = dlsym(drm, "drmModeFreeConnector");
    void (*free_encoder)(DrmEncoder *) = dlsym(drm, "drmModeFreeEncoder");
    void (*free_crtc)(DrmCrtc *) = dlsym(drm, "drmModeFreeCrtc");
    static const char *type_names[] = {
        "Unknown", "VGA", "DVI-I", "DVI-D", "DVI-A", "Composite", "SVIDEO",
        "LVDS", "Component", "DIN", "DP", "HDMI-A", "HDMI-B", "TV", "eDP",
        "Virtual", "DSI", "DPI", "Writeback", "SPI", "USB",
    };
    char found[64] = "";
    char only[64] = "";
    int connected = 0;
    DrmResources *res = get_resources ? get_resources(fd) : NULL;
    if (res && get_connector) {
        for (int c = 0; c < res->count_connectors && !found[0]; c++) {
            DrmConnector *conn = get_connector(fd, res->connectors[c]);
            if (!conn) continue;
            if (conn->connection == 1 /* DRM_MODE_CONNECTED */) {
                const char *type = conn->connector_type <
                        sizeof(type_names) / sizeof(type_names[0])
                    ? type_names[conn->connector_type] : "Unknown";
                char name[64];
                snprintf(name, sizeof name, "%s-%u", type, conn->connector_type_id);
                connected++;
                snprintf(only, sizeof only, "%s", name);
                if (conn->encoder_id && get_encoder && get_crtc) {
                    DrmEncoder *enc = get_encoder(fd, conn->encoder_id);
                    if (enc && enc->crtc_id) {
                        DrmCrtc *crtc = get_crtc(fd, enc->crtc_id);
                        if (crtc && (((int)crtc->width == width && (int)crtc->height == height) ||
                                     ((int)crtc->width == height && (int)crtc->height == width)))
                            snprintf(found, sizeof found, "%s", name);
                        if (crtc && free_crtc) free_crtc(crtc);
                    }
                    if (enc && free_encoder) free_encoder(enc);
                }
            }
            if (free_connector) free_connector(conn);
        }
    }
    if (res && free_resources) free_resources(res);
    dlclose(drm);
    const char *name = found[0] ? found : connected == 1 ? only : NULL;
    if (!name) return 0;
    snprintf(out, size, "%s", name);
    return 1;
}
