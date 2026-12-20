#version 150

// Item 446 渲染拆分单：像素化后处理的全屏 pass 顶点着色器（与 sandbox_fx.vsh 同一套 PostChain quad 约定）。
in vec4 Position;

uniform mat4 ProjMat;
uniform vec2 OutSize;

out vec2 texCoord;

void main(){
    vec4 outPos = ProjMat * vec4(Position.xy, 0.0, 1.0);
    gl_Position = vec4(outPos.xy, 0.2, 1.0);

    texCoord = Position.xy / OutSize;
}
