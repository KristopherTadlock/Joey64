#pragma once
// Panel rotation (design 03 section 6): the renderers draw in logical (landscape or
// square) geometry; the window is panel-native. The value is the DRM panel-orientation
// quarter turn (item 1's ShellDisplay), 0 on Android where the window system rotates.

namespace PanelRotation {

inline int normalize(int rotation) {
    switch (((rotation % 360) + 360) % 360) {
        case 90: return 90;
        case 180: return 180;
        case 270: return 270;
        default: return 0;
    }
}
inline bool swapsAxes(int rotation) { return rotation == 90 || rotation == 270; }
inline int logicalWidth(int panelW, int panelH, int rotation) {
    return swapsAxes(rotation) ? panelH : panelW;
}
inline int logicalHeight(int panelW, int panelH, int rotation) {
    return swapsAxes(rotation) ? panelW : panelH;
}
// VkSurfaceTransformFlagBitsKHR value that turns the logical image onto the panel, for
// swapchain preTransform when supportedTransforms offers it (zero cost). The panel is
// rotated `rotation` degrees from landscape, so the image turns the other way:
// 90 -> ROTATE_270 (0x8), 270 -> ROTATE_90 (0x2), 180 -> ROTATE_180 (0x4), 0 -> IDENTITY.
inline unsigned vkPreTransform(int rotation) {
    switch (normalize(rotation)) {
        case 90: return 0x00000008u;  // VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR
        case 180: return 0x00000004u; // VK_SURFACE_TRANSFORM_ROTATE_180_BIT_KHR
        case 270: return 0x00000002u; // VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR
        default: return 0x00000001u;  // VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
    }
}

} // namespace PanelRotation
