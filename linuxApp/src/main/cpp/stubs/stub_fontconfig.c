/* Stub libfontconfig for GLES-only handheld images (design section 3 inventory).
 *
 * libskiko-linux-*.so has a hard DT_NEEDED on libfontconfig.so.1, which a KMS image
 * with no X11/desktop GL does not provide, so Skiko would not load at
 * all. This stub satisfies the loader; every entry point reports "none"
 * (NULL/0), which Skia's font manager treats as no system fonts -- the
 * proof loads Rubik from lib/fonts itself, and item 4's real font
 * handling must not depend on fontconfig either. The supervisor only
 * puts stubs/ on the library path when the system library is missing
 * (or JOEY64_FORCE_STUBS=1, for host verification).
 */
#include <stddef.h>

long FcCharSetAddChar(void) { return 0; }
long FcCharSetCreate(void) { return 0; }
long FcCharSetDestroy(void) { return 0; }
long FcCharSetHasChar(void) { return 0; }
long FcConfigCreate(void) { return 0; }
long FcConfigDestroy(void) { return 0; }
long FcConfigGetFonts(void) { return 0; }
long FcConfigGetSysRoot(void) { return 0; }
long FcConfigSubstitute(void) { return 0; }
long FcDefaultSubstitute(void) { return 0; }
long FcFontMatch(void) { return 0; }
long FcFontRenderPrepare(void) { return 0; }
long FcFontSetAdd(void) { return 0; }
long FcFontSetCreate(void) { return 0; }
long FcFontSetDestroy(void) { return 0; }
long FcFontSetMatch(void) { return 0; }
long FcGetVersion(void) { return 0; }
long FcInitLoadConfigAndFonts(void) { return 0; }
long FcLangSetAdd(void) { return 0; }
long FcLangSetCreate(void) { return 0; }
long FcLangSetDestroy(void) { return 0; }
long FcLangSetHasLang(void) { return 0; }
long FcObjectSetBuild(void) { return 0; }
long FcObjectSetDestroy(void) { return 0; }
long FcPatternAddCharSet(void) { return 0; }
long FcPatternAddInteger(void) { return 0; }
long FcPatternAddLangSet(void) { return 0; }
long FcPatternAddString(void) { return 0; }
long FcPatternAddWeak(void) { return 0; }
long FcPatternCreate(void) { return 0; }
long FcPatternDestroy(void) { return 0; }
long FcPatternDuplicate(void) { return 0; }
long FcPatternEqual(void) { return 0; }
long FcPatternFilter(void) { return 0; }
long FcPatternGet(void) { return 0; }
long FcPatternGetBool(void) { return 0; }
long FcPatternGetCharSet(void) { return 0; }
long FcPatternGetInteger(void) { return 0; }
long FcPatternGetLangSet(void) { return 0; }
long FcPatternGetMatrix(void) { return 0; }
long FcPatternGetString(void) { return 0; }
long FcPatternRemove(void) { return 0; }
long FcStrCmpIgnoreCase(void) { return 0; }
void *FcPatternReference(void *pattern) { return pattern; }
