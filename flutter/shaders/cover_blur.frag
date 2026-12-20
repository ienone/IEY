// Effects.kt coverKernel. Work in physical pixels, sampling the cropped
// original on the horizontal pass and the intermediate image on the vertical.
#include <flutter/runtime_effect.glsl>

uniform vec2 viewport;
uniform vec3 ramp;
uniform float maxRadius;
uniform float sourceLeft;
uniform vec4 crop;
uniform vec2 axis;
uniform float retina;
uniform sampler2D inputImage;
uniform sampler2D original;
out vec4 fragColor;

vec2 photoUV(vec2 p) {
    vec2 uv = vec2((p.x - sourceLeft) / (viewport.x - sourceLeft), p.y / viewport.y);
    return crop.xy + uv * crop.zw;
}

vec4 sampleAt(vec2 p, vec2 lo) {
    vec2 at = clamp(p, lo, viewport - 0.5);
    return texture(inputImage, axis.x > 0.0 ? photoUV(at) : at / viewport);
}

void main() {
    vec2 p = FlutterFragCoord().xy;
    float t = dot(p, ramp.xy) + ramp.z;
    float radius = smoothstep(0.0, 1.0, t) * maxRadius;
    float edge = axis.x > 0.0 && sourceLeft > 0.0 ? ceil(sourceLeft) + 1.5 : 0.5;
    vec2 lo = vec2(edge, 0.5);
    vec2 center = clamp(p, lo, viewport - 0.5);
    vec4 sum = sampleAt(center, lo);
    float total = 1.0;
    if (radius >= 0.5) {
        float sigma = radius * 0.43;
        float exponent = -0.5 / (sigma * sigma);
        for (int tap = 1; tap <= 48; tap += 2) {
            float i = float(tap);
            if (i > radius + 1.0) break;
            float j = i + 1.0;
            float a = exp(i*i*exponent) * clamp(radius-i+1.0, 0.0, 1.0);
            float b = exp(j*j*exponent) * clamp(radius-j+1.0, 0.0, 1.0);
            float weight = a+b;
            vec2 d = axis * (i+b/max(weight, 0.000001));
            sum += weight * (sampleAt(center-d, lo) + sampleAt(center+d, lo));
            total += 2.0 * weight;
        }
    }
    fragColor = sum / total;
    // CaptionArtwork.kt retains the full-resolution photo above the blend band.
    if (retina > 0.0 && t < 0.22) {
        fragColor = mix(texture(original, photoUV(p)), fragColor, smoothstep(0.0, 0.22, t));
    }
}
