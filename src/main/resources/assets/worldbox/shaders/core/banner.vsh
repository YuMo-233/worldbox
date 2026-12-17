#version 150

// Item 372 P2 建城旗帜：竖直四边形，旗杆端（UV0.x=0）固定，自由端随时间摆动。
in vec3 Position;
in vec4 Color;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float GameTime;
uniform float SwayAmp;

out vec4 vColor;

void main() {
    vColor = Color;
    float t = GameTime * 6.0;
    float phase = Position.x * 0.8 + Position.z * 0.6;
    float w = SwayAmp * UV0.x * UV0.x;
    vec3 p = Position;
    p.x += sin(t + phase) * 0.55 * w;
    p.z += cos(t * 0.8 + phase) * 0.35 * w;
    p.y += sin(t * 1.3 + phase) * 0.18 * w;
    gl_Position = ProjMat * ModelViewMat * vec4(p, 1.0);
}
