#version 150

in vec3 Position;
in vec4 Color;
in vec2 CellCenter;
in float CellHash;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 vColor;
out vec2 vUV;
out float vSeed;
out vec3 vWorld;

void main() {
    vColor = Color;
    vUV = CellCenter;
    vSeed = CellHash;
    vWorld = Position;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
