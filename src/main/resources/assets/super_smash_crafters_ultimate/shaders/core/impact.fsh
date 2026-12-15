#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform ImpactUniforms {
    vec2 uResolution;
    vec2 uCenter;
    float uTime;
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

#define TAU 6.28318530718

// ========================================
// 共通ユーティリティ関数
// ========================================
float hash11(float n) {
    n = fract(n * 0.1031);
    n *= n + 33.33;
    n *= n + n;
    return fract(n);
}

uint hashU(uint n) {
    n = n * 747796405u + 2891336453u;
    n = ((n >> ((n >> 28u) + 4u)) ^ n) * 277803737u;
    return (n >> 22u) ^ n;
}

float randU(uint n) {
    return float(hashU(n) >> 8u) / 16777216.0;
}

mat2 rotate(float a) {
    float s = sin(a);
    float c = cos(a);
    return mat2(c, s, -s, c);
}

float gaussianMask(float d, float sigma) {
    float x = d / max(sigma, 1e-5);
    return 1.0 / (1.0 + exp(clamp(x * 1.702, -80.0, 80.0)));
}

// ========================================
// 中心位置・カメラシェイク設定
// ========================================
const float SHAKE_AMP     = 0.038;
const float SHAKE_ROT     = 0.035;
const float SHAKE_DECAY   = 5.5;

vec2 applyCameraShake(vec2 uv, float t) {
    float env = exp(-max(t, 0.0) * SHAKE_DECAY);
    if (env < 0.001) return uv;

    vec2 shift = (
        vec2(sin(t * 24.0 + 0.5), cos(t * 19.0 + 1.2)) * 0.70 +
        vec2(sin(t * 63.0 + 2.1), cos(t * 57.0 + 0.3)) * 0.30
    ) * SHAKE_AMP * env;

    float rot = sin(t * 21.0 + 0.8) * SHAKE_ROT * env;

    return rotate(rot) * (uv + shift);
}

// ========================================
// 合成用カラー設定（トゲボール・集中線）
// ========================================
const vec3 SHADOW_COLOR = vec3(1.0, 0.0, 0.0);
const vec3 RIM_COLOR    = vec3(1.0, 0.0, 0.0);
const vec3 BODY_COLOR   = vec3(0.0);
const vec3 LINE_COLOR   = vec3(1.0);

// ========================================
// 1. 背景モヤ（赤い衝撃波）
// ========================================
float hash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

// 4頂点分の hash31 を SIMD ベクトル化（元の hash31 と数学的に完全一致）
vec4 hash31x4(vec4 px, vec4 py, vec4 pz) {
    px = fract(px * 0.1031);
    py = fract(py * 0.1031);
    pz = fract(pz * 0.1031);
    vec4 d = px * (py + 33.33) + py * (pz + 33.33) + pz * (px + 33.33);
    px += d;
    py += d;
    pz += d;
    return fract((px + py) * pz);
}

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    vec3 u = f * f * (3.0 - 2.0 * f);

    vec4 ox = vec4(0.0, 1.0, 0.0, 1.0) + i.x;
    vec4 oy = vec4(0.0, 0.0, 1.0, 1.0) + i.y;
    vec4 n0 = hash31x4(ox, oy, vec4(i.z));
    vec4 n1 = hash31x4(ox, oy, vec4(i.z + 1.0));
    vec4 nz = mix(n0, n1, u.z);
    vec2 ny = mix(nz.xy, nz.zw, u.y);
    return mix(ny.x, ny.y, u.x);
}

float fbm(vec3 p) {
    float v = 0.0;
    float amp = 0.5;

    for (int i = 0; i < 4; i++) {
        v += noise(p) * amp;
        p = p * 2.03 + vec3(13.7, 5.2, 9.1);
        amp *= 0.5;
    }

    return v;
}

vec3 renderLayer1_RedFog(vec2 uv, float r) {
    vec2 dir = uv / max(r, 0.06);

    const float SPEED      = 0.65;
    const float SPACING    = 0.30;
    const float DISTORTION = 1.10;
    const float BLUR       = 1.0;
    const float DECAY      = 2.0;

    float travel = (r - uTime * SPEED) / SPACING;
    float baseId = floor(travel);

    float density = 0.0;
    vec2 dir25 = dir * 2.5;
    vec2 dir70 = dir * 7.0;
    vec2 dir45 = dir * 4.5;

    for (int i = -2; i <= 2; i++) {
        float id = baseId + float(i);

        float offset = mix(-0.25, 0.25, hash31(vec3(id, 8.2, 3.7)));
        float shape  = fbm(vec3(dir25, id * 3.71));
        float detail = fbm(vec3(dir70, id * 5.31));

        float distortion = (shape - 0.5) * DISTORTION + (detail - 0.5) * 0.35;
        float center = id + 0.5 + offset + distortion;

        float thickness = mix(0.16, 0.48, hash31(vec3(id, 2.7, 9.4)));
        thickness *= mix(0.65, 1.5, detail) * BLUR;

        float d = (travel - center) / thickness;
        float d2 = d * d;
        if (d2 > 20.0) continue; // exp(-10) < 0.00005

        float wave = exp(-0.5 * d2);
        float seed = hash31(vec3(id, 17.3, 4.1));
        float uneven = fbm(vec3(dir45, id * 7.13));

        wave *= pow(uneven, 1.5) * mix(0.5, 1.5, seed);
        density += wave;
    }

    vec3 p = vec3(dir * 3.5, travel * 0.8);
    vec3 warp = vec3(
        fbm(p + vec3(3.7, 1.3, 8.1)),
        fbm(p + vec3(8.3, 4.1, 2.7)),
        fbm(p + vec3(1.2, 9.2, 5.6))
    );

    float fog = fbm(p + (warp - 0.5) * 2.5);

    density *= mix(0.25, 1.5, fog);
    density += 0.12 * fog;
    density *= exp(-r * DECAY);
    density = 1.0 - exp(-density * 2.8);

    vec3 darkRed = vec3(0.40, 0.005, 0.01);
    vec3 red     = vec3(1.00, 0.035, 0.02);

    vec3 col = mix(darkRed, red, density);
    col *= density;

    return col;
}

// ========================================
// パーティクル共通構造体・設定（奥＆手前）
// ========================================
struct BlastParams {
    float speedR;
    int   count;
    float maxRadius;
    float angleStepDeg;
    float angleOffsetDeg;
    float seedOffset;
    float arcMin;
    float arcMax;
    float bigJagAmp;
    float smallJagAmp;
    float baseThick;
    float bodyBlur;
    float auraRadialMult;
    float auraBlur;
    float auraStrength;
    float sizeMin;
    float sizeMax;
    float coreGlowStrength;
    float coreBlur;
};

// --- 奥のパーティクル ---
const vec3  BACK_BODY_COLOR_INNER = vec3(1.0, 0.97, 0.45);
const vec3  BACK_BODY_COLOR_OUTER = vec3(1.0, 0.72, 0.22);
const float BACK_BODY_ALPHA_INNER = 0.55;
const float BACK_BODY_ALPHA_OUTER = 0.38;
const float BACK_ALPHA_END_RADIUS = 0.60;
const vec3  BACK_AURA_COLOR       = vec3(1.0, 0.04, 0.01);

const BlastParams BACK_BLAST = BlastParams(
    0.55, 6, 1.30, 200.0, 29.0, 37.0,
    0.45, 1.15, 0.145, 0.042, 0.036, 0.008,
    1.5, 0.090, 0.75, 1.0, 1.3, 0.0, 0.012
);

// --- 手前のパーティクル（個体差＋大きい個体ほど強く白発光） ---
const vec3  BODY_COLOR_INNER = vec3(1.0, 0.97, 0.72);
const vec3  BODY_COLOR_OUTER = vec3(1.0, 0.92, 0.38);
const vec3  FRONT_CORE_COLOR = vec3(1.0, 1.0, 1.0);
const float BODY_ALPHA_INNER = 1.30;
const float BODY_ALPHA_OUTER = 0.60;
const float ALPHA_END_RADIUS = 0.55;
const vec3  AURA_COLOR       = vec3(1.0, 0.04, 0.01);

const BlastParams FRONT_BLAST = BlastParams(
    0.82, 9, 1.25, 131.0, 0.0, 0.0,
    0.24, 0.72, 0.10, 0.02, 0.02, 0.005,
    1.5, 0.062, 0.85, 0.60, 1.45, 1.0, 0.012
);

vec2 randZigzag(float x, float seed) {
    float i = floor(x);
    float f = fract(x);
    float s = seed * 37.3;
    float v0 = hash11(i * 19.19 + s) * 2.0 - 1.0;
    float v1 = hash11((i + 1.0) * 19.19 + s) * 2.0 - 1.0;
    return vec2(mix(v0, v1, f), v1 - v0);
}

// zigzag (.x=val, .y=drv) と smooth (.z=val) を 1 回のハッシュ計算で同時に算出
vec3 randZigzagAndSmooth(float x, float seed) {
    float i = floor(x);
    float f = fract(x);
    float u = f * f * (3.0 - 2.0 * f);
    float s = seed * 37.3;
    float v0 = hash11(i * 19.19 + s) * 2.0 - 1.0;
    float v1 = hash11((i + 1.0) * 19.19 + s) * 2.0 - 1.0;
    float dv = v1 - v0;
    return vec3(v0 + dv * f, dv, v0 + dv * u);
}

vec3 bigJaggedAndSmooth(float x, float seed) {
    vec3 a = randZigzagAndSmooth(x,              seed + 1.3);
    vec3 b = randZigzagAndSmooth(x * 2.13 + 4.1, seed + 7.9);
    return vec3(
        a.x * 0.72 + b.x * 0.28,
        a.y * 0.72 + b.y * (0.28 * 2.13),
        a.z * 0.72 + b.z * 0.28
    );
}

vec2 smallJagged(float x, float seed) {
    vec2 a = randZigzag(x,              seed + 13.7);
    vec2 b = randZigzag(x * 2.31 + 2.9, seed + 29.1);
    float sum = a.x * 0.65 + b.x * 0.35;
    float drv = sign(sum) * (a.y * 0.65 + b.y * (0.35 * 2.31));
    return vec2(abs(sum), drv);
}

// 戻り値: .x = パーティクル本体マスク, .y = モヤマスク, .z = 白発光芯マスク
vec3 renderBlastMasks(float r, float rawAngle, float time, float aa, float bodyAlpha, BlastParams p) {
    float totalBody = 0.0;
    float totalAura = 0.0;
    float totalCore = 0.0;

    float cycleRate = p.speedR / p.maxRadius;
    float bodySigma = max(p.bodyBlur, aa);
    float auraSigma = max(p.auraBlur, aa);
    float coreSigma = max(p.coreBlur, aa);
    float skipDist  = (p.baseThick + p.bigJagAmp) * p.sizeMax * p.auraRadialMult + auraSigma * 5.5 + 0.12;
    float auraCut   = auraSigma * 6.0;
    float bodyCut   = max(bodySigma, coreSigma) * 6.0;
    float invR      = 1.0 / max(r, 0.025);
    float arcR      = max(r, 0.015);

    for (int i = 0; i < 12; i++) {
        if (i >= p.count) break;
        float fi = float(i);

        float t     = time * cycleRate - fi / float(p.count);
        float cycle = floor(t);
        float life  = fract(t);

        float segR = life * p.maxRadius;
        if (abs(r - segR) > skipDist) continue;

        float spawnId = cycle * float(p.count) + fi;

        float angleDeg = mod(mod(spawnId * p.angleStepDeg + p.angleOffsetDeg, 360.0) + 360.0, 360.0);
        float centerAngle = (angleDeg / 360.0) * TAU;

        float dirKey = mod(floor(angleDeg * 10.0 + 0.5), 3600.0);
        float seed   = hash11(dirKey * 0.137 + 1.7 + p.seedOffset) * 100.0;

        float sizeT     = hash11(seed + 11.7);
        float sizeScale = mix(p.sizeMin, p.sizeMax, sizeT);

        float arcMul       = mix(0.85, 1.25, sizeT);
        float halfArcAngle = clamp(mix(p.arcMin, p.arcMax, hash11(seed + 2.3)) * arcMul, 0.10, 1.35);

        float dAngle  = mod(rawAngle - centerAngle + 0.5 * TAU, TAU) - 0.5 * TAU;
        float arcDist = (abs(dAngle) - halfArcAngle) * arcR;
        if (arcDist > auraCut) continue;

        float clampedAngle = clamp(dAngle, -halfArcAngle, halfArcAngle);

        float growIn = smoothstep(0.0, 0.05, life);
        float sGrow  = growIn * sizeScale;
        float halfThick = p.baseThick * sGrow;

        float bigFreqOut = mix(4.0, 8.5, hash11(seed + 3.7));
        float bigFreqIn  = mix(4.0, 8.5, hash11(seed + 6.1));

        vec3 jBigOut = bigJaggedAndSmooth(clampedAngle * bigFreqOut, seed + 5.1);
        vec3 jBigIn  = bigJaggedAndSmooth(clampedAngle * bigFreqIn,  seed + 61.7);

        // オーラ（モヤ）
        float smoothOut = (jBigOut.z * 0.675 + 0.325) * p.bigJagAmp * sGrow;
        float smoothIn  = (jBigIn.z  * 0.675 + 0.325) * p.bigJagAmp * sGrow;

        float rOutAura = segR + (halfThick + smoothOut) * p.auraRadialMult;
        float rInAura  = segR - (halfThick + smoothIn)  * p.auraRadialMult;

        float drAura = max(r - rOutAura, rInAura - r);
        if (drAura < auraCut) {
            vec2 qAura = vec2(drAura, arcDist);
            float dAura = length(max(qAura, 0.0)) + min(max(qAura.x, qAura.y), 0.0);
            float auraBoost = mix(0.85, 1.15, sizeT);
            float aMask = pow(gaussianMask(dAura, auraSigma), 1.25) * p.auraStrength * auraBoost;
            totalAura = 1.0 - (1.0 - totalAura) * (1.0 - clamp(aMask, 0.0, 1.0));
        }

        // 本体が届かない位置なら smallJagged をスキップ
        if (arcDist > bodyCut) continue;
        float bigOffOut = (jBigOut.x * 0.675 + 0.325) * p.bigJagAmp * sGrow;
        float bigOffIn  = (jBigIn.x  * 0.675 + 0.325) * p.bigJagAmp * sGrow;
        float maxSmall  = p.smallJagAmp * sGrow;
        if (r - (segR + halfThick + bigOffOut + maxSmall) > bodyCut * 4.0) continue;
        if ((segR - halfThick - bigOffIn - maxSmall) - r > bodyCut * 4.0) continue;

        float smallFreqOut = bigFreqOut * mix(4.5, 7.0, hash11(seed + 4.9));
        float smallFreqIn  = bigFreqIn  * mix(4.5, 7.0, hash11(seed + 8.3));

        float bigSlopeOut = (jBigOut.y * 0.675 * p.bigJagAmp * sGrow * bigFreqOut) * invR;
        float bigSlopeIn  = (jBigIn.y  * 0.675 * p.bigJagAmp * sGrow * bigFreqIn)  * invR;

        vec2 jSmallOut = smallJagged(clampedAngle * smallFreqOut, seed + 17.3);
        vec2 jSmallIn  = smallJagged(clampedAngle * smallFreqIn,  seed + 41.9);

        float smallOffOut = jSmallOut.x * maxSmall;
        float smallOffIn  = jSmallIn.x  * maxSmall;

        float smallSlopeOut = (jSmallOut.y * maxSmall * smallFreqOut) * invR;
        float smallSlopeIn  = (jSmallIn.y  * maxSmall * smallFreqIn)  * invR;

        float rOutBody = segR + halfThick + bigOffOut + smallOffOut;
        float rInBody  = segR - halfThick - bigOffIn  - smallOffIn;

        float sOutB = bigSlopeOut + smallSlopeOut;
        float sInB  = bigSlopeIn  + smallSlopeIn;

        float dOutB = (r - rOutBody) * inversesqrt(1.0 + min(sOutB * sOutB, 14.0));
        float dInB  = (rInBody - r)  * inversesqrt(1.0 + min(sInB  * sInB,  14.0));
        float drBody = max(dOutB, dInB);

        vec2 qBody = vec2(drBody, arcDist);
        float dBody = length(max(qBody, 0.0)) + min(max(qBody.x, qBody.y), 0.0);

        float bMask = clamp(gaussianMask(dBody, bodySigma) * bodyAlpha, 0.0, 1.0);
        totalBody = 1.0 - (1.0 - totalBody) * (1.0 - bMask);

        if (p.coreGlowStrength > 0.0) {
            float glowAmt = pow(sizeT, 1.3) * p.coreGlowStrength;
            float dCore   = dBody + halfThick * 0.45;
            float cMask   = clamp(gaussianMask(dCore, coreSigma) * bodyAlpha, 0.0, 1.0) * glowAmt;
            totalCore = 1.0 - (1.0 - totalCore) * (1.0 - cMask);
        }
    }

    return vec3(totalBody, totalAura, totalCore);
}

// ========================================
// 稲妻（モヤ＆発光本体：折れ線SDF版＋中心最小細さ対応）
// ========================================
const float LT_SPEED_R          = 0.3;
const float LT_SEED_FPS         = 3.0;

const float LT_SCALE_INNER      = 0.45;
const float LT_SCALE_OUTER      = 2.5;
const float LT_SCALE_END_DIST   = 1.2;
const float LT_MIN_WIDTH_SCALE  = 0.1;
const float LT_WIDTH_CURVE      = 0.9;

const float LT_POINT_STEP       = 0.14;
const float LT_POINT_JITTER_X   = 0.35;
const float LT_POINT_JITTER_Y   = 0.055;

const float LT_SIDE_FREQ_R      = 12.0;
const float LT_SIDE_FREQ_L      = 13.0;
const float LT_SIDE_JAG_AMP     = 0.025;
const float LT_BASE_WIDTH       = 0.001;
const float LT_ZIGZAG_SMOOTH    = 0.10;

const vec3  LT_CORE_COLOR       = vec3(1.0, 1.0, 1.0);
const float LT_CORE_INSET_RATIO = 4.0;
const float LT_CORE_BLUR        = 0.008;

const vec3  LT_BODY_COLOR_INNER = vec3(1.0, 0.96, 0.55);
const vec3  LT_BODY_COLOR_OUTER = vec3(1.0, 0.85, 0.15);
const float LT_BODY_ALPHA_INNER = 1.15;
const float LT_BODY_ALPHA_OUTER = 0.65;
const float LT_ALPHA_END_RADIUS = 0.55;
const float LT_BODY_BLUR        = 0.002;

const vec3  LT_AURA_COLOR       = vec3(1.0, 0.04, 0.01);
const float LT_AURA_WIDTH_MULT  = 1.0;
const float LT_AURA_BLUR        = 0.035;
const float LT_AURA_STRENGTH    = 0.7;

// -30 + 60*n 度の6方向定数 cos/sin テーブル (-30, 30, 90, 150, 210, 270度)
const vec2 LT_DIR_CS[6] = vec2[6](
    vec2( 0.86602540, -0.5),
    vec2( 0.86602540,  0.5),
    vec2( 0.0,         1.0),
    vec2(-0.86602540,  0.5),
    vec2(-0.86602540, -0.5),
    vec2( 0.0,        -1.0)
);

float ltScaleAt(float x) {
    return mix(LT_SCALE_INNER, LT_SCALE_OUTER, clamp(max(x, 0.0) / LT_SCALE_END_DIST, 0.0, 1.0));
}

vec2 ltSegNormal(vec2 a, vec2 b) {
    vec2 d = b - a;
    return vec2(-d.y, d.x) * inversesqrt(max(dot(d, d), 1e-10));
}

vec2 ltSemiZigzag(float x, uint seed) {
    int i = int(floor(x));
    float f = fract(x);
    float u  = mix(f, f * f * (3.0 - 2.0 * f), LT_ZIGZAG_SMOOTH);
    float du = mix(1.0, 6.0 * f * (1.0 - f),   LT_ZIGZAG_SMOOTH);

    uint ui0 = uint(i + 100000);
    uint ui1 = uint(i + 100001);
    float v0 = randU(hashU(ui0) ^ seed) * 2.0 - 1.0;
    float v1 = randU(hashU(ui1) ^ seed) * 2.0 - 1.0;
    return vec2(mix(v0, v1, u), (v1 - v0) * du);
}

vec2 ltSideBoltWave(float x, uint seed) {
    vec2 a = ltSemiZigzag(x,              seed ^ 303u);
    vec2 b = ltSemiZigzag(x * 2.47 + 2.3, seed ^ 404u);
    return vec2(
        a.x * 0.65 + b.x * 0.35,
        a.y * 0.65 + b.y * (0.35 * 2.47)
    );
}

vec2 ltGetBoltPoint(int idx, float timeShift, uint seed) {
    float xWorld = float(idx) * LT_POINT_STEP + timeShift;

    float scale = ltScaleAt(xWorld);
    float pin   = smoothstep(0.0, 0.08, max(xWorld, 0.0));

    uint  h   = hashU(uint(idx + 100000) ^ seed);
    float ang = randU(h) * TAU;

    return vec2(
        xWorld + cos(ang) * (LT_POINT_STEP * LT_POINT_JITTER_X) * pin,
        sin(ang) * LT_POINT_JITTER_Y * scale * pin
    );
}

// 戻り値: .x = 黄色本体, .y = 赤いモヤ, .z = 白い発光芯
vec3 renderLightningMasks(vec2 uv, float r, float time, float aa, float bodyAlpha) {
    float distT      = clamp(r / LT_SCALE_END_DIST, 0.0, 1.0);
    float widthScale = mix(LT_MIN_WIDTH_SCALE, LT_SCALE_OUTER, pow(distT, LT_WIDTH_CURVE));
    float halfW      = LT_BASE_WIDTH * widthScale;
    float auraHalfW  = (halfW + LT_SIDE_JAG_AMP * 0.5 * widthScale) * LT_AURA_WIDTH_MULT;

    float totalBody = 0.0;
    float totalAura = 0.0;
    float totalCore = 0.0;

    uint patternFrame = uint(floor(max(time, 0.0) * LT_SEED_FPS));
    uint frameSeed    = hashU(patternFrame + 1u);

    float bodySigma = max(LT_BODY_BLUR, aa);
    float auraSigma = max(LT_AURA_BLUR, aa);
    float coreSigma = max(LT_CORE_BLUR, aa);
    float auraCut   = auraSigma * 6.0;
    float bodyCut   = max(bodySigma, coreSigma) * 6.0;
    float timeShift = time * LT_SPEED_R;

    for (int d = 0; d < 6; d++) {
        vec2 cs = LT_DIR_CS[d];
        // rotate(-baseAngle) * uv = (c*x + s*y, -s*x + c*y)
        vec2 p = vec2(cs.x * uv.x + cs.y * uv.y, -cs.y * uv.x + cs.x * uv.y);

        // 反対方向（後ろ側）を即スキップ
        if (-p.x > auraCut) continue;

        // 稲妻の最大横幅帯域外を即スキップ
        float maxY = LT_POINT_JITTER_Y * ltScaleAt(p.x + LT_POINT_STEP * 3.0) + auraHalfW + auraCut + LT_SIDE_JAG_AMP * widthScale;
        if (abs(p.y) > maxY) continue;

        uint jagSeed = hashU(frameSeed ^ hashU(uint(d) + 11u));
        uint ptSeed  = jagSeed ^ 505u;

        float dxSigned = max(-p.x, -r);
        float flowX = p.x - timeShift;
        int   ic    = int(floor(flowX / LT_POINT_STEP));

        vec2 Pprev = ltGetBoltPoint(ic - 3, timeShift, ptSeed);
        vec2 A     = ltGetBoltPoint(ic - 2, timeShift, ptSeed);
        vec2 B     = ltGetBoltPoint(ic - 1, timeShift, ptSeed);

        float minDistSq   = 1e10;
        float bestSign    = 1.0;
        vec2  bestClosest = A;

        for (int k = -2; k <= 2; k++) {
            vec2 Pnext = ltGetBoltPoint(ic + k + 2, timeShift, ptSeed);

            vec2  ba = B - A;
            float t  = clamp(dot(p - A, ba) / max(dot(ba, ba), 1e-6), 0.0, 1.0);
            vec2  cls = A + ba * t;
            vec2  diff = p - cls;
            float distSq = dot(diff, diff);

            if (distSq < minDistSq) {
                minDistSq   = distSq;
                bestClosest = cls;

                vec2 nAB  = ltSegNormal(A, B);
                vec2 nRef = nAB;
                if (t <= 0.0)      nRef = ltSegNormal(Pprev, A) + nAB;
                else if (t >= 1.0) nRef = nAB + ltSegNormal(B, Pnext);

                bestSign = (dot(diff, nRef) >= 0.0) ? 1.0 : -1.0;
            }

            Pprev = A;
            A     = B;
            B     = Pnext;
        }

        float minDist = sqrt(minDistSq);
        float dyAura  = minDist - auraHalfW;
        if (dyAura > auraCut) continue;

        vec2  qAura = vec2(dxSigned, dyAura);
        float dAura = length(max(qAura, 0.0)) + min(max(qAura.x, qAura.y), 0.0);
        float aMask = pow(gaussianMask(dAura, auraSigma), 1.25) * LT_AURA_STRENGTH;
        totalAura = 1.0 - (1.0 - totalAura) * (1.0 - clamp(aMask, 0.0, 1.0));

        // 本体が届かない距離ならサイドノイズ計算をスキップ
        if (minDist > halfW + LT_SIDE_JAG_AMP * widthScale + bodyCut * 4.5) continue;

        float signedDist = bestSign * minDist;
        float sideX  = bestClosest.x - timeShift;
        vec2  jSideR = ltSideBoltWave(sideX * LT_SIDE_FREQ_R, jagSeed ^ 606u);
        vec2  jSideL = ltSideBoltWave(sideX * LT_SIDE_FREQ_L, jagSeed ^ 707u);

        float offR   = (jSideR.x * 0.65 + 0.35) * LT_SIDE_JAG_AMP * widthScale;
        float offL   = (jSideL.x * 0.65 + 0.35) * LT_SIDE_JAG_AMP * widthScale;
        float slopeR = jSideR.y * 0.65 * LT_SIDE_JAG_AMP * widthScale * LT_SIDE_FREQ_R;
        float slopeL = jSideL.y * 0.65 * LT_SIDE_JAG_AMP * widthScale * LT_SIDE_FREQ_L;

        float dRight = (signedDist - (halfW + offR)) * inversesqrt(1.0 + min(slopeR * slopeR, 16.0));
        float dLeft  = (-(halfW + offL) - signedDist) * inversesqrt(1.0 + min(slopeL * slopeL, 16.0));
        float dyBody = max(dRight, dLeft);

        vec2  qBody = vec2(dxSigned, dyBody);
        float dBody = length(max(qBody, 0.0)) + min(max(qBody.x, qBody.y), 0.0);

        float bMask = clamp(gaussianMask(dBody, bodySigma) * bodyAlpha, 0.0, 1.0);
        totalBody = 1.0 - (1.0 - totalBody) * (1.0 - bMask);

        float dCore = dBody + halfW * LT_CORE_INSET_RATIO;
        float cMask = clamp(gaussianMask(dCore, coreSigma) * bodyAlpha, 0.0, 1.0);
        totalCore = 1.0 - (1.0 - totalCore) * (1.0 - cMask);
    }

    return vec3(totalBody, totalAura, totalCore);
}

// ========================================
// トゲボール（モヤ・縁取り・本体）
// ========================================
const float GLOBAL_SIZE = 3.4;
const float BASE_RADIUS = 0.030;

const float ROT_SPEED_A = 0.55;
const float ROT_SPEED_B = 0.7;

const float PULSE_SPEED_A = 16.0;
const float PULSE_AMP_A   = 0.160;

const float PULSE_SPEED_B = 18.264;
const float PULSE_AMP_B   = 0.230;

const float SUB_PULSE_SPEED = 1.0;
const float SUB_PULSE_AMP   = 0.08;

const float SPIKE_MIN_AMP   = 0.06;
const float SPIKE_MAX_AMP   = 0.86;
const float SPIKE_MIN_SPEED = 2.8;
const float SPIKE_MAX_SPEED = 10.4;

const int   SPIKES_A      = 16;
const float LENGTH_A_MIN  = 0.018;
const float LENGTH_A_MAX  = 0.06;
const float WIDTH_A_MIN   = 0.008;
const float WIDTH_A_MAX   = 0.018;
const float RADIUS_A      = BASE_RADIUS * 1.00;

const int   SPIKES_B      = 28;
const float LENGTH_B_MIN  = 0.006;
const float LENGTH_B_MAX  = 0.052;
const float WIDTH_B_MIN   = 0.006;
const float WIDTH_B_MAX   = 0.014;
const float RADIUS_B      = BASE_RADIUS * 1.08;

const float BODY_BLUR       = 0.0015;
const float CORE_BLUR       = 0.0105;

const float SHADOW_SCALE    = 3.0;
const float SHADOW_BLUR     = 0.01;
const float SHADOW_STRENGTH = 1.0;
const int   SHADOW_STEPS    = 6;

const float RIM_WIDTH       = 0.00065;
const float RIM_BLUR        = 0.0020;
const float RIM_STRENGTH    = 0.7;

float cross2(vec2 a, vec2 b) {
    return a.x * b.y - a.y * b.x;
}

float segmentDistanceSq(vec2 p, vec2 a, vec2 b) {
    vec2 v = b - a;
    vec2 q = p - a;
    float t = clamp(dot(q, v) / max(dot(v, v), 1e-9), 0.0, 1.0);
    q -= v * t;
    return dot(q, q);
}

float sdTriangle(vec2 p, vec2 a, vec2 b, vec2 c) {
    float d = min(
        segmentDistanceSq(p, a, b),
        min(
            segmentDistanceSq(p, b, c),
            segmentDistanceSq(p, c, a)
        )
    );

    bool inside =
        cross2(b - a, p - a) >= 0.0 &&
        cross2(c - b, p - b) >= 0.0 &&
        cross2(a - c, p - c) >= 0.0;

    return sqrt(d) * (inside ? -1.0 : 1.0);
}

float ballPulse(float time, float mainSpeed, float mainAmp, float subSpeedScale, float phase) {
    float mainWave = sin(time * mainSpeed + phase) * mainAmp;
    float subWave  = sin(time * SUB_PULSE_SPEED * subSpeedScale + phase + 1.7) * SUB_PULSE_AMP;
    return 1.0 + mainWave + subWave;
}

float sdSpikeLayer(
    vec2 p,
    float time,
    float radius,
    int spikeCount,
    float lenMin, float lenMax,
    float widMin, float widMax,
    float rotSpeed,
    float pulseScale,
    float seedOffset
) {
    p /= pulseScale;
    float rLoc = length(p);
    float d = rLoc - radius;

    // 中心コアのさらに内側（トゲ底辺より内側）ならトゲは一切寄与しない
    if (rLoc < radius * 0.60) return d * pulseScale;

    p = rotate(-time * rotSpeed) * p;
    float pAngle = atan(p.y, p.x);
    float maxSpikeLen = lenMax * (1.0 + SPIKE_MAX_AMP);
    float maxSpikeRad = radius + maxSpikeLen;

    // レイヤー全体の外接円より十分遠ければ下界を返して終了
    float invCount = 1.0 / float(spikeCount);
    // トゲ1本の最大半角（幅と傾きを含む余裕）
    float maxAngSpread = atan((widMax * 2.5) / max(radius * 0.5, 1e-4)) + 0.12;

    for (int i = 0; i < 32; i++) {
        if (i >= spikeCount) break;

        float fi = float(i);
        float seed = fi * 19.731 + seedOffset * 13.17;

        float angle = (fi + (hash11(seed + 1.0) - 0.5) * 1.6) * invCount * TAU;

        // 角度差が大きいトゲは、現在距離 d より遠ければ即スキップ
        // ローカル座標ではトゲは +Y 方向 (pi/2) に伸びるため、回転前角度は angle + pi/2
        float spikeDir = angle + 1.57079632679;
        float angDiff = abs(mod(pAngle - spikeDir + 0.5 * TAU, TAU) - 0.5 * TAU);
        if (angDiff > maxAngSpread) {
            // 円弧方向の下界距離が既に d 以上ならスキップ
            float lowerBound = rLoc * sin(min(angDiff - maxAngSpread, 1.57079632679));
            if (lowerBound >= d) continue;
        }

        float baseLength = mix(lenMin, lenMax, pow(hash11(seed + 2.0), 1.4));
        float spikeSpeed = mix(SPIKE_MIN_SPEED, SPIKE_MAX_SPEED, hash11(seed + 4.0));
        float spikeAmp   = mix(SPIKE_MIN_AMP,   SPIKE_MAX_AMP,   hash11(seed + 5.0));
        float phase      = hash11(seed + 6.0) * TAU;
        float pulse      = sin(time * spikeSpeed + phase);

        float spikeLength = baseLength * (1.0 + pulse * spikeAmp);
        // 半径方向の下界チェック：トゲ先端より現在の最短距離 d だけ遠くにいれば不要
        if (rLoc - (radius + spikeLength) >= d) continue;

        float baseWidth = mix(widMin, widMax, pow(hash11(seed + 3.0), 1.25));
        float width = baseWidth * (1.0 + pulse * spikeAmp * 0.35);
        float lean  = (hash11(seed + 7.0) - 0.5) * width * 1.5;

        vec2 local = rotate(-angle) * p;
        vec2 a = vec2(-width, radius * 0.62);
        vec2 b = vec2( width, radius * 0.62);
        vec2 c = vec2( lean,  radius + spikeLength);

        d = min(d, sdTriangle(local, a, b, c));
    }

    return d * pulseScale;
}

// 戻り値: .x = トゲ本体, .y = トゲボールの放射ブラーモヤ, .z = トゲボールのぼかした縁取り
vec3 renderSpikeBallMasks(vec2 uv, float r) {
    float size = max(GLOBAL_SIZE, 0.0001);
    vec2 p = uv / size;
    float rP = r / size;
    float t = uTime;
    float aa = 0.5 / (uResolution.y * size);

    float scaleA = ballPulse(t, PULSE_SPEED_A, PULSE_AMP_A, PULSE_SPEED_B / PULSE_SPEED_A, 1.3);
    float scaleB = ballPulse(t, PULSE_SPEED_B, PULSE_AMP_B, PULSE_SPEED_A / PULSE_SPEED_B, 7.9);

    float maxRadA = (RADIUS_A + LENGTH_A_MAX * (1.0 + SPIKE_MAX_AMP)) * scaleA;
    float maxRadB = (RADIUS_B + LENGTH_B_MAX * (1.0 + SPIKE_MAX_AMP)) * scaleB;
    float maxBodyRad = max(maxRadA, maxRadB);

    // 放射ブラーモヤ全体の外接円より完全に外なら全0で即リターン
    float maxShadowRad = maxRadA * SHADOW_SCALE + max(SHADOW_BLUR * 1.5, aa) * 6.5;
    if (rP > maxShadowRad) {
        return vec3(0.0);
    }

    float body = 0.0;
    float rim  = 0.0;

    // トゲ本体・縁取りの有効範囲内のみ SDF を計算
    float bodyMargin = max(max(BODY_BLUR, CORE_BLUR), max(RIM_BLUR, aa)) * 6.5 + RIM_WIDTH;
    if (rP <= maxBodyRad + bodyMargin) {
        float coreA = rP - (RADIUS_A * 0.92 * scaleA);
        float coreB = rP - (RADIUS_B * 0.86 * scaleB);
        float softCore = max(
            gaussianMask(coreA, max(CORE_BLUR, aa)),
            gaussianMask(coreB, max(CORE_BLUR, aa))
        );

        // 中心コアが完全に不透明ならトゲSDF・モヤ・縁取りすべて不要
        if (softCore >= 0.999) {
            return vec3(1.0, 0.0, 0.0);
        }

        float dA = sdSpikeLayer(
            p, t, RADIUS_A, SPIKES_A,
            LENGTH_A_MIN, LENGTH_A_MAX, WIDTH_A_MIN, WIDTH_A_MAX,
            ROT_SPEED_A, scaleA, 1.3
        );
        float dB = sdSpikeLayer(
            p, t, RADIUS_B, SPIKES_B,
            LENGTH_B_MIN, LENGTH_B_MAX, WIDTH_B_MIN, WIDTH_B_MAX,
            ROT_SPEED_B, scaleB, 7.9
        );
        float d = min(dA, dB);

        body = max(gaussianMask(d, max(BODY_BLUR, aa)), softCore);
        if (body >= 0.999) {
            return vec3(1.0, 0.0, 0.0);
        }

        rim = clamp(gaussianMask(d - RIM_WIDTH, max(RIM_BLUR, aa)) * RIM_STRENGTH, 0.0, 1.0);
    }

    // トゲボールの放射ブラーモヤ
    float shadow = 0.0;
    float weightSum = 0.0;
    for (int k = 0; k < SHADOW_STEPS; k++) {
        float fk = (float(k) + 0.5) / float(SHADOW_STEPS);
        float s  = mix(1.0, SHADOW_SCALE, fk);
        float blurK = max(mix(SHADOW_BLUR * 0.6, SHADOW_BLUR * 1.5, fk), aa);
        float w = 1.0 - fk * 0.65;
        weightSum += w;

        // このステップの外接円より十分遠ければ sdSpikeLayer をスキップ（寄与 0）
        if (rP > maxRadA * s + blurK * 6.0) continue;

        float dK = sdSpikeLayer(
            p / s, t, RADIUS_A, SPIKES_A,
            LENGTH_A_MIN, LENGTH_A_MAX, WIDTH_A_MIN, WIDTH_A_MAX,
            ROT_SPEED_A, scaleA, 1.3
        ) * s;

        shadow += gaussianMask(dK, blurK) * w;
    }

    shadow = pow(shadow / max(weightSum, 1e-5), 1.25) * SHADOW_STRENGTH;

    return vec3(body, shadow, rim);
}

// ========================================
// 集中線（最初インパクト -> すぐ標準 -> 2秒かけて細く短く）
// ========================================
vec3 applySpeedLines(vec3 bgCol, float r, float rawAngle) {
    if (r < 0.03) return bgCol;

    float time = max(uTime, 0.0);

    float impact = exp(-time * 14.0);
    float calm   = smoothstep(0.18, 2.2, time);

    uint frame = uint(floor(time * 20.0));
    uint frameSeed = hashU(frame);

    float baseCount = floor(mix(90.0, 120.0, randU(frameSeed + 1u)));
    float count     = floor(baseCount * mix(1.0, 0.85, calm) + 40.0 * impact);

    float density = mix(0.35, 0.80, randU(frameSeed + 2u));
    density = mix(density, 0.96, impact);
    density *= mix(1.0, 0.65, calm);

    float rotation = randU(frameSeed + 3u);

    float a = fract(rawAngle / TAU + 0.5 + rotation);

    float slot = a * count;
    float baseId = floor(slot);

    float aa = 0.5 * count / (TAU * max(r, 0.00001) * uResolution.y);

    float widthScale = mix(1.0, 0.40, calm) + 1.6 * impact;

    float line = 0.0;

    for (int i = -1; i <= 1; i++) {
        float cell = baseId + float(i);
        uint id = uint(mod(cell, count));

        uint seed = hashU(frameSeed ^ hashU(id));

        if (randU(seed + 1u) > density)
            continue;

        float center = randU(seed + 2u);

        float startR = mix(0.12, 0.45, pow(randU(seed + 3u), 0.8));
        startR = clamp(startR - 0.10 * impact + 0.20 * calm, 0.04, 0.68);
        if (r <= startR) continue;

        float maxWidth  = mix(0.015, 0.25, pow(randU(seed + 4u), 2.0)) * widthScale;
        float sharpness = mix(0.7, 2.5, randU(seed + 5u));

        float t = clamp((r - startR) / max(0.75 - startR, 0.08), 0.0, 1.0);
        float width = pow(t, sharpness) * maxWidth;

        float local = slot - (cell + center);

        float mask =
            smoothstep(-aa, aa, local + width) -
            smoothstep(-aa, aa, local - width);

        line = max(line, mask);
    }

    float lineAlpha = mix(0.30, 0.18, calm) + 0.40 * impact;

    return mix(bgCol, LINE_COLOR, line * lineAlpha);
}

// ========================================
// メイン描画
// 1. 背景モヤ -> 2. トゲモヤ -> 3-4. 奥パーティクル
// -> 5. 手前パーティクルモヤ -> 6. 稲妻モヤ -> 7. 手前パーティクル本体(+白発光)
// -> 8. 発光稲妻本体 -> 9. トゲ縁取り -> 10. トゲ本体 -> 11. 集中線
// ========================================
void main() {
    vec2 fragCoord = texCoord * uResolution;
    vec2 uv = (fragCoord - uCenter * uResolution) / uResolution.y;
    uv = applyCameraShake(uv, uTime);
    float r = length(uv);
    float rawAngle = atan(uv.y, uv.x);
    float aa = 0.75 / uResolution.y;

    // トゲボールのマスク（中心の完全不透明領域は他レイヤーを丸ごとスキップ）
    vec3 spikeMasks = renderSpikeBallMasks(uv, r);
    if (spikeMasks.x >= 0.999) {
        vec3 col = applySpeedLines(BODY_COLOR, r, rawAngle);
        fragColor = vec4(col, 1.0);
        return;
    }

    // 稲妻のマスク
    float ltRadialT = clamp(r / LT_ALPHA_END_RADIUS, 0.0, 1.0);
    float ltAlpha   = mix(LT_BODY_ALPHA_INNER, LT_BODY_ALPHA_OUTER, ltRadialT);
    vec3 ltBodyCol  = mix(LT_BODY_COLOR_INNER, LT_BODY_COLOR_OUTER, ltRadialT);
    vec3 ltMasks    = renderLightningMasks(uv, r, uTime, aa, ltAlpha);

    // 手前パーティクルのマスク
    float frontRadialT = clamp(r / ALPHA_END_RADIUS, 0.0, 1.0);
    float frontAlpha   = mix(BODY_ALPHA_INNER, BODY_ALPHA_OUTER, frontRadialT);
    vec3 frontCol      = mix(BODY_COLOR_INNER, BODY_COLOR_OUTER, frontRadialT);
    vec3 frontMasks    = renderBlastMasks(r, rawAngle, uTime, aa, frontAlpha, FRONT_BLAST);

    // 稲妻または手前パーティクルで完全に不透明に覆われる場合、背景モヤと奥パーティクルをスキップ
    float coverFront = max(max(ltMasks.x, ltMasks.z), max(frontMasks.x, frontMasks.z));
    vec3 col = vec3(0.0);

    if (coverFront < 0.999) {
        // 奥パーティクルのマスク
        float backRadialT = clamp(r / BACK_ALPHA_END_RADIUS, 0.0, 1.0);
        float backAlpha   = mix(BACK_BODY_ALPHA_INNER, BACK_BODY_ALPHA_OUTER, backRadialT);
        vec3 backCol      = mix(BACK_BODY_COLOR_INNER, BACK_BODY_COLOR_OUTER, backRadialT);
        vec3 backMasks    = renderBlastMasks(r, rawAngle, uTime, aa, backAlpha, BACK_BLAST);

        // 1. 背景モヤ（奥レイヤーのトゲモヤ等で完全に覆われていない場合のみ計算）
        if (spikeMasks.y < 0.999 && backMasks.x < 0.999 && backMasks.y < 0.999) {
            col = renderLayer1_RedFog(uv, r);
        }

        // 2. トゲボールのモヤ
        col = mix(col, SHADOW_COLOR, spikeMasks.y);

        // 3. 奥パーティクルのモヤ
        col = mix(col, BACK_AURA_COLOR, backMasks.y);

        // 4. 奥パーティクル本体
        col = mix(col, backCol, backMasks.x);

        // 5. 手前パーティクルのモヤ
        col = mix(col, AURA_COLOR, frontMasks.y);

        // 6. 稲妻のモヤ
        col = mix(col, LT_AURA_COLOR, ltMasks.y);
    }

    // 7. 手前パーティクル本体（大きい個体ほど中心が白く強く発光）
    col = mix(col, frontCol, frontMasks.x);
    col = mix(col, FRONT_CORE_COLOR, frontMasks.z);

    // 8. 発光稲妻本体（黄色本体 -> 中心の白い発光）
    col = mix(col, ltBodyCol, ltMasks.x);
    col = mix(col, LT_CORE_COLOR, ltMasks.z);

    // 9. トゲボールのぼかした縁取り
    col = mix(col, RIM_COLOR, spikeMasks.z);

    // 10. トゲボール本体
    col = mix(col, BODY_COLOR, spikeMasks.x);

    // 11. 集中線
    col = applySpeedLines(col, r, rawAngle);

    fragColor = vec4(col, 1.0);
}
