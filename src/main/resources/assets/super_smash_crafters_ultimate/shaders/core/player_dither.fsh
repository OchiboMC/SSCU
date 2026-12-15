#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D PlayerSampler;

layout(std140) uniform DitherUniforms {
    float uOpacity;
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

const float BAYER4[16] = float[16](
     0.0 / 16.0,  8.0 / 16.0,  2.0 / 16.0, 10.0 / 16.0,
    12.0 / 16.0,  4.0 / 16.0, 14.0 / 16.0,  6.0 / 16.0,
     3.0 / 16.0, 11.0 / 16.0,  1.0 / 16.0,  9.0 / 16.0,
    15.0 / 16.0,  7.0 / 16.0, 13.0 / 16.0,  5.0 / 16.0
);

void main() {
    vec4 col = texture(PlayerSampler, texCoord);
    if (col.a <= 0.01) discard;
    ivec2 px = ivec2(gl_FragCoord.xy) & 3;
    float threshold = BAYER4[px.y * 4 + px.x];
    if (uOpacity <= threshold) discard;
    fragColor = col;
}
