/* Stub libX11 for GLES-only handheld images (design section 3 inventory).
 *
 * libskiko-linux-*.so has a hard DT_NEEDED on libX11.so.6, which a KMS image
 * with no X11/desktop GL does not provide, so Skiko would not load at
 * all. This stub satisfies the loader; every entry point reports "none"
 * (NULL/0), which Skia's font manager treats as no system fonts -- the
 * proof loads Rubik from lib/fonts itself, and item 4's real font
 * handling must not depend on fontconfig either. The supervisor only
 * puts stubs/ on the library path when the system library is missing
 * (or JOEY64_FORCE_STUBS=1, for host verification).
 */
#include <stddef.h>

long XCloseDisplay(void) { return 0; }
long XCreateGC(void) { return 0; }
long XFree(void) { return 0; }
long XFreeGC(void) { return 0; }
long XGetGeometry(void) { return 0; }
long XGetWindowAttributes(void) { return 0; }
long XInitImage(void) { return 0; }
long XOpenDisplay(void) { return 0; }
long XPutImage(void) { return 0; }
long XQueryTree(void) { return 0; }
long XResourceManagerString(void) { return 0; }
long XrmGetResource(void) { return 0; }
long XrmGetStringDatabase(void) { return 0; }
