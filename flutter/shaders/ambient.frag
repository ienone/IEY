// Same mesh and uniform order as android/app/src/main/kotlin/studio/iey/theme/Ambient.kt.
#include <flutter/runtime_effect.glsl>

uniform vec2 viewport;
uniform float time;
uniform vec3 c0; uniform vec3 c1; uniform vec3 c2; uniform vec3 c3;
out vec4 fragColor;

void main() {
    vec2 xy = FlutterFragCoord().xy;
    vec2 uv = xy / viewport;
    vec2 q = uv + 0.12 * sin(uv.yx * 4.1 + vec2(time, -time * 0.72));
    float a = smoothstep(-0.12, 1.03, q.x + 0.15 * sin(q.y * 5.1 - time));
    float b = smoothstep(0.04, 1.1, q.y + 0.20 * sin(q.x * 4.6 + time));
    vec3 col = mix(mix(c3,c2,a),mix(c0,c1,a),b);
    float halo = 1.0 - smoothstep(0.05, 0.64, length((q - vec2(0.63,0.31)) * vec2(1.1,0.84)));
    col = mix(col, c0, 0.21 * halo);
    float noise = fract(52.9829189 * fract(dot(xy, vec2(0.06711056,0.00583715)))) - 0.5;
    fragColor = vec4(col + noise / 255.0, 1.0);
}
