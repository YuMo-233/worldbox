#version 150

in vec3 Position;
in vec4 Color;
in vec2 CellCenter;
in float CellHash;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float BoardSize;
uniform float ShoulderRadius;
uniform float DropDepth;

out vec4 vColor;
out vec3 vWorld;
out vec3 vNormal;
out vec2 vFlow;
out float vHash;

void main() {
    float size = BoardSize;
    float center = 0.5 * size;
    float lo = center - size;
    float hi = center + size;

    vec3 world = Position;

    // 顶点在世界域哪条边外侧，取外法线（顶行贴海面、两轴都在域内，法线取向上即可）。
    float dx = world.x < lo ? -1.0 : (world.x > hi ? 1.0 : 0.0);
    float dz = world.z < lo ? -1.0 : (world.z > hi ? 1.0 : 0.0);
    vec3 outward;
    if (length(vec2(dx, dz)) > 0.0) {
        outward = normalize(vec3(dx, 0.0, dz));
    } else {
        outward = vec3(0.0, 0.0, 1.0);
    }

    float t = CellCenter.y;
    float d = t * DropDepth;
    float cosT = clamp(1.0 - d / ShoulderRadius, 0.0, 1.0);
    float sinT = sqrt(max(0.0, 1.0 - cosT * cosT));
    vec3 normal = normalize(outward * sinT + vec3(0.0, 1.0, 0.0) * cosT);

    vColor = Color;
    vWorld = world;
    vNormal = normal;
    vFlow = CellCenter;
    vHash = CellHash;

    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
