/* drm_panel.c against fake_libdrm.c (LD_LIBRARY_PATH set by CTest). */
#include "drm_panel.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int failures = 0;

static void rotation(const char *value, int want) {
    if (value) setenv("FAKE_DRM_ORIENTATION", value, 1);
    else unsetenv("FAKE_DRM_ORIENTATION");
    int got = drm_panel_rotation(42);
    if (got != want) {
        printf("FAIL orientation %s: %d, want %d\n", value ? value : "absent", got, want);
        failures++;
    }
}

static void connector(const char *what, int w, int h, const char *want) {
    char name[64] = "";
    int known = drm_display_connector(42, w, h, name, sizeof name);
    if (known != (want != NULL) || (want && strcmp(name, want) != 0)) {
        printf("FAIL %s: %d \"%s\", want %s\n", what, known, name, want ? want : "unknown");
        failures++;
    }
}

int main(void) {
    rotation("0", 0);
    rotation("1", 180);
    rotation("2", 90);
    rotation("3", 270);
    rotation("9", -1);
    rotation(NULL, -1);
    if (drm_panel_rotation(-1) != -1) { printf("FAIL no fd\n"); failures++; }

    connector("panel, native size", 480, 640, "DSI-1");
    connector("panel, turned drawable", 640, 480, "DSI-1");
    connector("only one connected, other size", 800, 600, "DSI-1");
    setenv("FAKE_DRM_HDMI", "1", 1);
    connector("docked, HDMI size", 1920, 1080, "HDMI-A-1");
    connector("docked, panel size", 640, 480, "DSI-1");
    connector("docked, no match", 800, 600, NULL);

    printf(failures ? "FAILED\n" : "all passed\n");
    return failures ? 1 : 0;
}
