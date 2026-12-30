#version 150

in vec3 Position; // local right/up, ending time (-1 for native partial ticks)
in vec2 UV0;
in vec4 Anchor; // first point and sprite height
in vec4 PathTurn; // observed waypoint and starting time
in vec4 PathEnd; // last point and waypoint time

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 CameraPos;
uniform vec2 YawCS;
uniform float PixelsPerBlock;
uniform float OrthoPixelsPerBlock;
uniform float NearCullRadius;
uniform float MinSpritePixels;
uniform vec2 MotionClock; // same for the whole draw, seconds and native partial tick
uniform float DotSize;

out vec2 vUv;

float fraction(float now, float start, float end) {
    return clamp((now - start) / max(end - start, 0.000001), 0.0, 1.0);
}

void main() {
    vUv = UV0;
    bool live = Position.z < 0.0;
    float now = live ? MotionClock.y : MotionClock.x;
    float endAt = live ? 1.0 : Position.z;
    vec3 feet = PathEnd.xyz;
    if (now < PathEnd.w) {
        feet = mix(Anchor.xyz, PathTurn.xyz, fraction(now, PathTurn.w, PathEnd.w));
    } else if (now < endAt) {
        feet = mix(PathTurn.xyz, PathEnd.xyz, fraction(now, PathEnd.w, endAt));
    }
    if (DotSize > 0.0) {
        gl_Position = ProjMat * ModelViewMat * vec4(feet.x + Position.x * DotSize,
                feet.y, feet.z + Position.y * DotSize, 1.0);
        return;
    }
    if (NearCullRadius > 0.0 && distance(feet.xz, CameraPos.xz) < NearCullRadius) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    float px = Anchor.w * (OrthoPixelsPerBlock > 0.0 ? OrthoPixelsPerBlock
            : PixelsPerBlock / max(1.0, distance(feet, CameraPos)));
    vec2 local = Position.xy * max(1.0, MinSpritePixels / max(px, 0.0001));
    vec2 right = vec2(-YawCS.x, -YawCS.y);
    vec2 up = vec2(-YawCS.y, YawCS.x);
    vec2 xz = feet.xz + local.x * right + local.y * up;
    gl_Position = ProjMat * ModelViewMat * vec4(xz.x, feet.y, xz.y, 1.0);
}
