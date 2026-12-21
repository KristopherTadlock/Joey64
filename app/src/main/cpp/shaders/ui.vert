#version 450
// The UI layer / panel-rotation turn pass (design 03 sections 4 and 6).
// One full-screen triangle from the vertex index. uTurn rotates the sampled
// image (the turn pass); the UI pass passes 0.
layout(push_constant) uniform Push { int uTurn; int uFlipY; int uBlend; } push;
layout(location = 0) out vec2 vUv;
void main() {
    vec2 p = vec2(float((gl_VertexIndex & 1) << 2), float((gl_VertexIndex & 2) << 1)) - 1.0;
    vec2 q = p;
    if (push.uTurn == 90) q = vec2(p.y, -p.x);
    else if (push.uTurn == 180) q = -p;
    else if (push.uTurn == 270) q = vec2(-p.y, p.x);
    vUv = q * 0.5 + 0.5;
    gl_Position = vec4(p, 0.0, 1.0);
}
