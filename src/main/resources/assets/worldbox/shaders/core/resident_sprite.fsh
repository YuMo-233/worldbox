#version 150

in vec2 vUv;
uniform sampler2D SpriteMap;
uniform vec4 ColorModulator;
uniform float DotSize;
out vec4 fragColor;

void main() {
    vec4 color = DotSize > 0.0 ? vec4(248.0 / 255.0, 252.0 / 255.0, 252.0 / 255.0, 1.0)
            : texture(SpriteMap, vUv) * ColorModulator;
    if (color.a < 0.5) discard;
    fragColor = color;
}
