/* What the shell asks DRM about the display (design 01 section 5, item 13): on SDL's KMSDRM
 * file descriptor, through a dlopen'd libdrm. Split from shell_jni.c so drm_panel_test.c can
 * run it against a fake libdrm.so.2. */
#pragma once
#include <stddef.h>

/* The panel's quarter turn from the connector's "panel orientation" property:
 * 0/90/180/270, or -1 when unknown (no libdrm, no property). */
int drm_panel_rotation(int fd);

/* The connector driving the current drawable ("HDMI-A-1", "eDP-1", ...) into out; 1 when it
 * could be told, else 0 (no libdrm, several connected connectors and none matches the
 * drawable size). The active connector is the connected one whose encoder's CRTC matches the
 * drawable (either orientation: a turned panel's drawable is swapped); a single connected
 * connector is taken as-is. */
int drm_display_connector(int fd, int width, int height, char *out, size_t size);
