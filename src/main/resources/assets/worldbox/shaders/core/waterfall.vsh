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
uniform float Time;
uniform float LayerFan;
uniform float LayerSpeed;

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

    // Item 426：外层扇开幕的垂面越落越往外斜（o = R + Fan*u^1.3），
    // 法线在肩口圆化的基础上再按扇开坡度往上倾，光照才对得上扇形。
    float fallSpan = max(0.001, DropDepth - ShoulderRadius);
    float uFall = clamp((d - ShoulderRadius) / fallSpan, 0.0, 1.0);
    float slope = LayerFan * 1.3 * pow(uFall, 0.3) / fallSpan;
    vec3 normal = normalize(outward * sinT + vec3(0.0, 1.0, 0.0) * (cosT + slope * sinT));

    // Item 426：顶点波纹——幕面沿外法线方向按双频正弦起伏，振幅随落差增大；
    // 顶行（t=0）振幅为零，保证与海面无缝衔接。
    float waveAmp = 0.45 * t;
    float wave = sin(CellCenter.x * 0.05 + CellHash * 6.2831853 + Time * 2.0 * LayerSpeed + t * 9.0)
            + 0.5 * sin(CellCenter.x * 0.11 - Time * 3.1 * LayerSpeed + t * 17.0);
    world += outward * wave * waveAmp;

    vColor = Color;
    vWorld = world;
    vNormal = normal;
    vFlow = CellCenter;
    vHash = CellHash;

    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
