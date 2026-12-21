#version 450
// Premultiplied UI layer over the game (uBlend=1, blend ONE/ONE_MINUS_SRC_ALPHA),
// or the opaque turn image (uBlend=0). uFlipY: the UI texture's first row is
// the top of the UI; the turn image is a Vulkan image, sampled as stored.
layout(push_constant) uniform Push { int uTurn; int uFlipY; int uBlend; } push;
layout(set = 0, binding = 0) uniform sampler2D uSrc;
layout(location = 0) in vec2 vUv;
layout(location = 0) out vec4 oColor;
void main() {
    vec2 uv = vUv;
    if (push.uFlipY != 0) uv.y = 1.0 - uv.y;
    vec4 c = texture(uSrc, uv);
    oColor = push.uBlend != 0 ? c : vec4(c.rgb, 1.0);
}
