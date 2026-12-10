// The engine's foliage material (foliage.slang, foliage_shadow.slang): how a plant mesh bends, wiggles, jiggles, gives
// way and sways in the environment's air, and how it looks. A plant is a mesh instance: its origin is its pivot, its
// vertex colour marks the parts that move most, and its third UVs may hold where each of its parts grows (a blade's
// root, a frond's tip, a leaf's middle), on the plant's ground plane in units of `partScale` metres.
//
// Each motion is one shape of plant, chosen by the material's `motion`: its building blocks are below, then the shapes.
// Positions are camera-relative metres in dittocode's axes (y up); the air is read from the environment's rings,
// horizontally (x, z), in wind units: local wind in metres per second over LOCAL_WIND_SCALE, so 1 is the fastest air
// the local wind carries. Angles are degrees, turns whole turns.
//
// @sensitive
module foliage_material;

import render.common;
import render.mesh;
import render.material;
import modules.grass_common;
import modules.wind;
import modules.foliage_motion;

static const float TURN = 6.28318530718;

/// grass_common's ripple slope tilt and full-shiver height, which the water's flow reads in.
static const float RIPPLE_TILT = 5.0;
static const float RIPPLE_HEIGHT = 0.004;

/// The plant shapes `motion` picks.
public static const uint FOLIAGE_STILL = 0;
public static const uint FOLIAGE_SAPLING = 1;       // a young tree bent at its pivot, its leaves pushed and shimmering
public static const uint FOLIAGE_REEDS = 2;         // a clump bent at its pivot, wiggling and swaying
public static const uint FOLIAGE_FERN = 3;          // fronds (third UVs: their tips) turning about the plant's up axis
public static const uint FOLIAGE_BLADES = 4;        // blades (third UVs: their roots) bending about their roots
public static const uint FOLIAGE_TREE = 5;          // the engine's tree motion
public static const uint FOLIAGE_FALLEN_LEAVES = 6; // loose leaves (third UVs: their middles) lifted, kicked and carried
public static const uint FOLIAGE_GRASS = 7;         // a grass clump (third UVs: blade roots) bent by trampling and the wind
public static const uint FOLIAGE_BUSH = 8;          // a bush rocking at its pivot, its leaves turning, fluttering, pressed down
public static const uint FOLIAGE_FLOWERS = 9;       // flowers (third UVs: their roots) bending and rocking, tips pushed
public static const uint FOLIAGE_STEMS = 10;        // stems (third UVs: their roots; vertex green: how much a part bends)
public static const uint FOLIAGE_ROSETTE = 11;      // leaves (third UVs: their roots) shoved, jiggling, squashed flat
public static const uint FOLIAGE_FRONDS = 12;       // large flat fronds (third UVs: their tips) turning and squashing
public static const uint FOLIAGE_BEND = 13;         // one motion alone, to show it: bent at the pivot
public static const uint FOLIAGE_JIGGLE = 14;       // jiggled by the air at the pivot
public static const uint FOLIAGE_JIGGLE_HERE = 15;  // jiggled by the air at each vertex
public static const uint FOLIAGE_WIGGLE = 16;       // wiggled by the air at the pivot
public static const uint FOLIAGE_PUSH = 17;         // pushed aside by bodies and the wind at each vertex
public static const uint FOLIAGE_SQUASH = 18;       // squashed flat by bodies and trampling at each vertex
public static const uint FOLIAGE_CLUMPS = 19;       // a clump of stems (third UVs: their roots) bending, rocking, tips pushed
public static const uint FOLIAGE_PIVOTS = 20;       // pivot painted (second UVs: its element in pivotMap), each element bending

/// What `show` draws in place of the material's colour.
public static const uint SHOW_MATERIAL = 0;
public static const uint SHOW_MOTION = 1;           // what moves the plant, as each motion shows it
public static const uint SHOW_VERTEX_COLOUR = 2;    // the vertex colour's channels `showChannels` keeps

/// The foliage material's parameters, bound as `foliage`.
public struct FoliageParameters {
    [Color] public float4 baseColor;        // times baseColorMap, and the vertex colour as much as vertexTint says
    [Color] public float4 subsurfaceColor;  // what light through the leaves takes on, with two-sided foliage shading
    public float4 opacityChannels;          // the opacity: these weights of opacityMap's channels, plus opacityBias
    public float4 showChannels;             // the vertex colour's channels SHOW_VERTEX_COLOUR keeps (1 keeps one)
    [Range(0.0, 1.0)] public float vertexTint;
    [Range(0.0, 1.0)] public float roughness;
    [Range(0.0, 1.0)] public float specular;
    [Range(0.0, 1.0)] public float opacityCutoff; // a pixel whose opacity is below it is cut away: 0 cuts none
    public float opacityBias;
    [Variants("DefaultLit TwoSidedFoliage")] public float twoSidedFoliage; // 1 shades as two-sided foliage, 0 as default lit
    public float show;                      // SHOW_*
    public float motion;                    // FOLIAGE_*
    public float scaleFactor;               // how much less a plant scaled up bends, per unit of extra scale
    public float partScale;                 // metres in a unit of the third UVs' part positions
    public float swayGroundOffset;          // metres below the pivot a sapling's or reeds' sway starts from
    public float swayHeight;                // metres over which their sway grows to full: 0 none
    public float doubleSample;              // 1: fronds read the air at two points along each
    public float windMaskBlue;              // 1: a tree's shimmer only where its vertex blue says
    public float axisScaling;               // 1: a tree's motion scales with its scale along each axis
    public float normalUp;                  // how far its normal turns to straight up on both faces, as grass often shades
    public float worldNormal;               // 1: its normal is the mesh's on both faces, as Unreal's world-space normals are
    public float pivotTrunkSway;            // pivot painted: radians a root element turns at its tip per m/s of wind
    public float pivotBranchBend;           // pivot painted: radians the rest turn at their tips per m/s of wind
    public float pivotPush;                 // pivot painted: radians they turn at their tips pushed fully by a body
    public float pivotFlutter;              // pivot painted: the share of their bend that gusts come and go by
    public float groundBlendHeight;         // metres over the drawn ground within which its foot takes on the ground: 0 none
};

/// A vertex, or a pixel, as the motions read it.
public struct FoliagePoint {
    public float3 position;    // camera-relative: before the offset at a vertex, as drawn at a pixel
    public float3 local;       // in the plant's own space, its rotation and scale undone
    public float3 normal;      // world, unit
    public float4 color;       // the vertex colour
    public float2 uv1;         // the second UVs: a pivot-painted plant's element
    public float2 uv2;         // the third UVs: where the vertex's part grows
    public float3 camera;      // the camera in the world
    public float time;         // game seconds
    public float4x4 model;     // the plant's model matrix

    public float3 absolute() { return position + camera; }
    public float3 pivot() { return float3(model[0][3], model[1][3], model[2][3]); }

    /// A point in the plant's own space, camera-relative.
    public float3 toWorld(float3 p) { return mul(model, float4(p, 1.0)).xyz; }

    /// A vector in the plant's own space in the world, turned and scaled as the plant is.
    public float3 toWorldVector(float3 v) { return mul(float3x3(model[0].xyz, model[1].xyz, model[2].xyz), v); }

    /// The plant's up axis in the world, as long as the plant is scaled along it.
    public float3 up() { return toWorldVector(float3(0.0, 1.0, 0.0)); }
    public float scaleY() { return length(up()); }

    /// Where the third UVs say the vertex's part grows, [height] metres up the plant's own space, camera-relative.
    public float3 part(float scale, float height) { return toWorld(float3(uv2.x * scale, height, uv2.y * scale)); }
};

/// Vertex [v] of [instance], standing at camera-relative [world] before it moves, its world [normal], the camera at
/// world [camera], at [time].
public FoliagePoint foliageVertex(MeshVertex v, MeshInstance instance, float3 world, float3 normal, float3 camera, float time) {
    FoliagePoint p;
    p.position = world;
    p.local = v.position;
    p.normal = normalize(normal);
    p.color = v.color;
    p.uv1 = v.uv1;
    p.uv2 = v.uv2;
    p.camera = camera;
    p.time = time;
    p.model = instance.model;
    return p;
}

/// [pixel] where it is drawn, its vertices moved, the camera at world [camera], at [time].
public FoliagePoint foliagePixel(MaterialPixel pixel, float3 camera, float time) {
    FoliagePoint p;
    p.position = pixel.relative;
    p.local = localPositionOf(pixel.instance, pixel.relative);
    p.normal = pixel.front ? pixel.normal : -pixel.normal;
    p.color = pixel.color;
    p.uv1 = pixel.uv1;
    p.uv2 = pixel.uv2;
    p.camera = camera;
    p.time = time;
    p.model = pixel.instance.model;
    return p;
}

// ---- The air, where a camera-relative point stands. Beyond a ring it reads still.

/// The local wind at [p]: its air (xy) and how far it has carried what grows there (zw), in wind units.
public float4 windAt(GrassBlades air, float3 p) {
    return air.wind.value(p.xz) / LOCAL_WIND_SCALE;
}

/// windAt averaged over five reads: [p] and [texels] of the wind ring's texels either way along each axis.
public float4 windBlurredAt(GrassBlades air, float3 p, float texels) {
    float reach = texels * air.wind.params.texelSize;
    float4 sum = air.wind.value(p.xz) + air.wind.value(p.xz + float2(reach, 0.0)) + air.wind.value(p.xz - float2(reach, 0.0)) +
        air.wind.value(p.xz + float2(0.0, reach)) + air.wind.value(p.xz - float2(0.0, reach));
    return sum / 5.0 / LOCAL_WIND_SCALE;
}

/// The world's prevailing wind at [p], in wind units, less where wind blockers shelter it.
public float2 prevailingWindAt(GrassBlades air, float3 p) {
    return globalWind(air.prevailingWind, p.xz) * (1.0 - air.wind.shelter(p.xz)) / LOCAL_WIND_SCALE;
}

/// How bodies trample what grows at [p]: the bend ring's bend (xy) and swing (zw), grass's trampling.
public float4 trampleAt(GrassBlades air, float3 p) {
    return air.bend.value(p.xz);
}

/// How bodies push plants aside at [p]: the interaction bubbles' push (xy) and swing (zw).
public float4 bubblesAt(GrassBlades air, float3 p) {
    return air.bubbles.value(p.xz);
}

/// The water's ripples where a plant stands.
public struct FoliageWater {
    public float2 tilt;           // the ripples' slope, as much as the environment's grass tilts by it
    public float disturbance;     // how hard the ripples shiver plants: up to a half, as they shiver grass
    public float2 flow;           // where a passing ripple carries the water under it, as fast as the surface stands above rest
    public float2 drift;          // how far that water is carried uphill as the surface moves
};

/// The water at [p], from the ripples ring as the environment's grass reads it. The water has no flow of its own, so
/// its flow is a passing ripple's: a ripple travels down its slope where it is rising and up it where it is falling,
/// and the water under it moves along its travel as far as the surface stands above rest, and is carried uphill as fast
/// as the surface moves (both in full ripples, RIPPLE_HEIGHT).
public FoliageWater waterAt(GrassBlades air, float3 p) {
    FoliageWater w;
    w.tilt = float2(0.0, 0.0);
    w.disturbance = 0.0;
    w.flow = float2(0.0, 0.0);
    w.drift = float2(0.0, 0.0);
    Blade at = {};
    at.root = float3(p.x + air.grass.camera.x, 0.0, p.z + air.grass.camera.z);
    float3 water = air.waterAt(at);
    if (all(water == 0.0)) return w;
    w.tilt = water.xy;
    w.disturbance = water.z;
    float4 here = air.water.value(p.xz);
    float2 downhill = water.xy / RIPPLE_TILT;
    float steepness = length(downhill);
    float2 uphill = steepness > 1e-6 ? -downhill / steepness : float2(0.0, 0.0);
    float change = here.x - here.y;
    float2 travel = change > 0.0 ? -uphill : (change < 0.0 ? uphill : float2(0.0, 0.0));
    w.flow = clamp(here.x / RIPPLE_HEIGHT, -1.0, 1.0) * travel;
    w.drift = saturate(abs(change) / RIPPLE_HEIGHT) * uphill;
    return w;
}

// ---- The building blocks.

/// The offset turning [position] by [turns] whole turns about the axis along [axis] through [pivot]. An axis longer or
/// shorter than a unit is taken as it is, which scales the turn's reach as it turns.
public float3 turnOffset(float3 axis, float turns, float3 pivot, float3 position) {
    float3 v = position - pivot;
    float angle = turns * TURN;
    float c = cos(angle);
    return v * c + cross(axis, v) * sin(angle) + axis * dot(axis, v) * (1.0 - c) - v;
}

/// How much less a plant scaled up along its up axis bends: 1 unscaled, growing by [factor] of the extra scale.
public float stiffness(FoliagePoint p, float factor) {
    return (p.scaleY() - 1.0) * factor + 1.0;
}

/// A motion's offset, and the normal turned with it.
public struct FoliageMove {
    public float3 offset;
    public float3 normal;
};

/// Tips [position] about [pivot] towards [bend] (horizontal x, z; any length, saturated), by up to [maxAngle] degrees,
/// less on a plant [k] times as stiff, at most 89°, turning [normal] with it. Its axis, across the bend, leans a tenth
/// down, so a slight bend twists as it tips.
public FoliageMove bend(float2 bend, float maxAngle, float k, float3 pivot, float3 position, float3 normal) {
    float3 axis = normalize(float3(bend.y, -0.1, -bend.x));
    float turns = saturate(length(bend)) * (min(maxAngle / k, 89.0) / 360.0);
    FoliageMove b;
    b.offset = turnOffset(axis, turns, pivot, position);
    b.normal = normalize(normal + turnOffset(axis, turns, float3(0.0, 0.0, 0.0), normal));
    return b;
}

/// A seed for a plant at world [pivot]: the fractions of its centimetres across.
public float wiggleSeed(float3 pivot) {
    float2 f = frac(pivot.xz * 100.0);
    return f.x + f.y;
}

/// Rocks the vertex about [pivot] by [maxAngle] degrees (more on a plant scaled up, by [scaleFactor] of its extra
/// scale) times [amount], about an axis wandering in a figure of sines a tenth below the level and never made unit
/// length, so the rocking swells and fades as it wanders. Higher vertices and the parts [mask] marks lag behind by
/// [floppiness]; [speed] sets the pace; [seed] its start.
public float3 wiggle(FoliagePoint p, float amount, float maxAngle, float floppiness, float speed, float mask, float3 pivot, float seed, float scaleFactor) {
    float k = (p.scaleY() - 1.0) * saturate(scaleFactor) + 1.0;
    float lag = floppiness * 0.05 * p.absolute().y + mask * (floppiness * k / 10.0);
    float phase = seed * 10.0 + (p.time - lag) * (speed / k);
    float3 axis = -float3(sin(TURN * (phase * 6.99)), 0.1, sin(TURN * (phase * 7.33)));
    return turnOffset(axis, k * maxAngle / 360.0, pivot, p.position) * amount;
}

/// A seed for a plant at world [pivot]: its centimetres across, summed.
public float jiggleSeed(float3 pivot) {
    return (pivot.x + pivot.y + pivot.z) * 100.0;
}

/// Shivers the vertex along each axis by up to [maxMagnitude] metres times [amount] (less on a plant scaled up), in
/// ripples [size] metres across the world, its clock running [speed] times 7.33, 5.26 and 6.73 a second along x, y and
/// z, later the higher above [pivot], and [timeDistortion] seconds earlier at the parts [mask] marks.
public float3 jiggle(FoliagePoint p, float amount, float maxMagnitude, float size, float speed, float timeDistortion, float mask, float seed,
                     float scaleFactor, float3 pivot) {
    float inverse = 1.0 / stiffness(p, scaleFactor);
    float3 frequency = float3(7.33, 5.26, 6.73) * speed;
    float clock = p.time + (p.position.y - pivot.y) / 10.0 - mask * (timeDistortion * inverse);
    float3 phase = p.absolute() / (inverse * size) + frac(seed * 69.0 * frequency) + clock * frequency;
    return sin(TURN * phase) * (maxMagnitude * inverse) * amount;
}

/// Pushes the vertex aside by [push] (horizontal x, z) times [maxPush] metres, more on a plant scaled up, and down by
/// two thirds of that times [pushDown]: foliage_motion's vertexPusher.
public float3 push(FoliagePoint p, float2 push, float pushDown, float maxPush) {
    return vertexPusher(push, pushDown, maxPush, scaleResponse(p.scaleY(), 0.75));
}

/// Turns the vertex about the vertical through [pivot] by [push]'s share across [direction]'s horizontal, times
/// [maxAngle] degrees: a part turning on its stem.
public float3 turnOnStem(FoliagePoint p, float2 push, float maxAngle, float3 direction, float3 pivot) {
    float2 d = normalize(direction).xz;
    float turns = dot(float2(-d.y, d.x), push) * (maxAngle / 360.0);
    return turnOffset(float3(0.0, -1.0, 0.0), turns, pivot, p.position);
}

/// Tips the vertex down about [pivot], across [direction]'s horizontal (an axis as long as that is), by [amount] / 3.33
/// turns: a part pressed down.
public float3 pressDown(FoliagePoint p, float3 pivot, float3 direction, float amount) {
    float3 axis = cross(float3(0.0, 1.0, 0.0), direction * float3(1.0, 0.0, 1.0));
    return turnOffset(axis, amount / 3.33, pivot, p.position);
}

/// Pulls the vertex down to 5 cm above the plant's origin, all the way (99%) at [mask] 1, along the world's up by the
/// plant's up axis's height.
public float3 squash(FoliagePoint p, float mask) {
    return float3(0.0, p.up().y * (-(p.local.y - 0.05) * saturate(mask)) * 0.99, 0.0);
}

/// 0 within [centreRadius] metres of the plant's up axis, rising to 1 over [falloff] metres.
public float cylinderMask(FoliagePoint p, float centreRadius, float falloff) {
    return saturate(max(length(p.local.xz) - centreRadius, 0.0) / falloff);
}

/// The height above the plant's pivot over [maxHeight] metres of its scaled height.
public float heightMask(FoliagePoint p, float maxHeight) {
    return (p.position.y - p.pivot().y) / (p.scaleY() * maxHeight);
}

/// The height in the plant's own space, in the world's scale, over [maxHeight] metres, not below 0.
public float localHeightMask(FoliagePoint p, float maxHeight) {
    return max(p.local.y * p.scaleY() / maxHeight, 0.0);
}

/// [offset] kept from taking the vertex below 3 cm above camera-relative height [floor].
public float3 keepAbove(FoliagePoint p, float3 offset, float floor) {
    return float3(offset.x, max(floor + 0.03, p.position.y + offset.y) - p.position.y, offset.z);
}

/// 1 − (1 − x)^[power].
public float invertedPower(float x, float power) {
    return 1.0 - pow(max(abs(1.0 - x), 0.000001), power);
}

/// [v] moved [minus] towards zero along each axis, stopping there.
public float2 towardsZero(float2 v, float minus) {
    return max(abs(v) - minus, 0.0) * sign(v);
}

public float2 safeNormalize(float2 v) {
    return v * rsqrt(max(dot(v, v), 1e-12));
}

public float3 safeNormalize(float3 v) {
    return v * rsqrt(max(dot(v, v), 1e-12));
}

/// The faint, fast rolling of grass in wind at the vertex: foliage_motion's shimmer of [intensity] times [weight],
/// rolling along the world's z at [speed].
public float3 shimmerAt(FoliagePoint p, float intensity, float weight, float speed) {
    Shimmer s;
    s.direction = float2(0.0, 1.0);
    s.speed = speed;
    s.strength = weight * intensity;
    return shimmer(p.absolute(), float3(0.0, 0.0, 0.0), s, 0.0, p.time);
}

/// Where a plant's part grows and points.
public struct FoliagePart {
    public float3 root;
    public float3 tip;
    public float3 direction;
    public float gradient;      // how far along the part the vertex stands, root 0, tip 1
    public float seed;
};

/// A frond growing from the plant's origin towards its tip, which the third UVs hold ([scale] metres a unit), on the
/// plant's ground plane; its tip [reach] of the way out.
public FoliagePart frondOf(FoliagePoint p, float scale, float reach) {
    float3 tip = float3(p.uv2.x, 0.0, p.uv2.y) * scale;
    FoliagePart f;
    f.root = p.toWorld(float3(0.0, 0.0, 0.0));
    f.tip = p.toWorld(reach * tip);
    f.direction = p.toWorldVector(safeNormalize(tip));
    f.gradient = length(p.local) / max(length(tip), 1e-6);
    f.seed = frac(p.uv2.x + p.uv2.y);
    return f;
}

/// A part rooted where the third UVs say ([scale] metres a unit), [rootHeight] metres up the plant's own space. The
/// meshes carry no tips, so each vertex stands for its own part's tip, [reach] of the way from the plant's origin.
public FoliagePart stemOf(FoliagePoint p, float scale, float rootHeight, float reach) {
    FoliagePart s;
    s.root = p.part(scale, rootHeight);
    s.tip = p.toWorld(reach * p.local);
    s.direction = safeNormalize(s.tip - s.root);
    s.gradient = 1.0;
    s.seed = frac(p.uv2.x + p.uv2.y);
    return s;
}

// ---- The plant shapes: each the offset of point [p] in metres, and its normal.

/// A sapling's and reeds' sway: the plant leans (5 ± 1) / 60 of a turn about a level axis across its place in the
/// world, breathing over four seconds, more the higher above its pivot ([groundOffset] metres below it) up to
/// [height] metres.
float3 sway(FoliagePoint p, float groundOffset, float height) {
    if (height <= 0.0) return float3(0.0, 0.0, 0.0);
    float3 pivot = p.pivot();
    float3 at = pivot + p.camera;
    float rise = saturate((p.position.y - pivot.y + groundOffset) / height);
    float3 axis = -normalize(float3(at.z * 100.0, 0.01, -at.x * 100.0));
    float breath = sin(TURN * (frac(at.z * 100.0 / 16.0) + p.time * 0.25));
    float turns = (breath + 4.0) / 4.0 * (2.0 / 60.0);
    return rise * turnOffset(axis, turns, pivot, p.position);
}

FoliageMove moved(float3 offset, float3 normal) {
    FoliageMove m;
    m.offset = offset;
    m.normal = normal;
    return m;
}

float red(FoliagePoint p) { return p.color.r; }

/// The bend a sapling feels at its pivot: the ripples, the wind, trampling and bodies.
float2 saplingBend(GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    FoliageWater water = waterAt(air, pivot);
    float2 wind = windAt(air, pivot).xy * 0.5;
    float4 trample = trampleAt(air, pivot);
    float4 bubbles = bubblesAt(air, pivot);
    return (water.tilt + air.water.flow(pivot.xz).zw) * 0.25 + wind + (trample.xy + (bubbles.xy + bubbles.zw) + trample.zw) / 2.0;
}

FoliageMove sapling(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    FoliageWater water = waterAt(air, pivot);
    float2 wind = windAt(air, pivot).xy * 0.5;
    float4 trample = trampleAt(air, pivot);
    float4 bubbles = bubblesAt(air, pivot);
    // The water's tilt and its own flow, as the reference's sapling reads its water's normals and velocity.
    float2 bent = (water.tilt + air.water.flow(pivot.xz).zw) * 0.25 + wind + (trample.xy + (bubbles.xy + bubbles.zw) + trample.zw) / 2.0;
    FoliageMove b = bend(bent, 45.0, stiffness(p, f.scaleFactor), pivot, p.position, p.normal);
    float amount = saturate(length(water.disturbance * 0.25 + (wind + (trample.zw + bubbles.zw))));
    float3 wiggled = wiggle(p, amount, 12.5, 0.5, 0.66, red(p), pivot, wiggleSeed(pivot + p.camera), 0.75);
    float4 here = bubblesAt(air, p.position);
    float3 pushed = push(p, here.xy + windAt(air, p.position).xy + here.zw, length(here.xy), 0.15) * red(p);
    float3 shimmered = shimmerAt(p, 0.3, 0.3, 0.3) * red(p);
    return moved(b.offset + wiggled + pushed + (sway(p, f.swayGroundOffset, f.swayHeight) + shimmered), p.normal);
}

/// What reeds show of their air at their pivot: the bubbles, the ripples and the wind.
float2 reedsSeen(GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    return bubblesAt(air, pivot).xy + (waterAt(air, pivot).tilt * 0.1 + windAt(air, pivot).xy);
}

FoliageMove reeds(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    float2 fromWater = waterAt(air, pivot).tilt * 0.1;
    float2 wind = windAt(air, pivot).xy * 0.5;
    float4 bubbles = bubblesAt(air, pivot);
    FoliageMove b = bend(fromWater + (wind + bubbles.xy), 33.0, stiffness(p, f.scaleFactor), pivot, p.position, p.normal);
    float amount = saturate(length(wind + (fromWater + bubbles.zw)));
    float3 wiggled = wiggle(p, amount, 6.0, 1.0, 0.33, red(p), pivot, wiggleSeed(pivot + p.camera), 0.75);
    float3 shimmered = shimmerAt(p, 0.3, 0.3, 0.3) * red(p);
    return moved(b.offset + wiggled + (shimmered + sway(p, f.swayGroundOffset, f.swayHeight)), p.normal);
}

FoliageMove fern(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    float2 frond = p.toWorldVector(float3(safeNormalize(p.uv2).x, 0.0, safeNormalize(p.uv2).y)).xz;
    float2 across = float2(-frond.y, frond.x);
    float3 tip = p.part(f.partScale, 0.0);
    float3 halfway = p.toWorld(float3(p.uv2.x, 0.0, p.uv2.y) * (f.partScale * 0.5));
    float4 atTip = bubblesAt(air, tip);
    float4 atHalf = bubblesAt(air, halfway);
    float2 swing = atTip.zw + atHalf.zw;
    float2 bubbled = (atTip.xy + atHalf.xy) / 2.0 + swing / 2.0;
    float2 wind = (windBlurredAt(air, tip, 1.5).xy + windBlurredAt(air, halfway, 1.5).xy) / 2.0;
    float3 turned = turnOffset(float3(0.0, -1.0, 0.0), dot(across, bubbled + wind) / 10.0, pivot, p.position);
    float outer = cylinderMask(p, 0.0, 0.5);
    float3 wiggled = wiggle(p, length(abs(swing) + abs(wind)) * 2.0, 12.5, 0.5, 0.66, outer, pivot, frac(p.uv2.x + p.uv2.y), 0.75);
    float3 shimmered = shimmerAt(p, 0.5, 0.5, 0.5);
    float4 atPivot = bubblesAt(air, pivot);
    float pressed = saturate(length(abs(atPivot.xy) + abs(atPivot.zw)) * 1.5);
    float3 offset = (turned + (wiggled + shimmered) * (1.0 - pressed * 0.8)) * outer;
    return moved(offset + squash(p, pressed), p.normal);
}

/// What blades show of the air at their root: the trampling and the wind.
float2 bladesSeen(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 root = p.part(f.partScale, 0.0);
    return trampleAt(air, root).xy + windAt(air, root).xy;
}

FoliageMove blades(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 root = p.part(f.partScale, 0.0);
    FoliageWater water = waterAt(air, root);
    float4 trample = trampleAt(air, root);
    float2 wind = windAt(air, root).xy;
    float2 bent = (water.tilt + water.drift) * 0.25 + (trample.xy * 1.5 + wind);
    float3 offset = bend(bent, 90.0, 1.0, root, p.position, p.normal).offset * pow(red(p), 0.3);
    float upright = 1.0 - saturate(length(trample.xy));
    float amount = length(abs(trample.zw) + (water.disturbance + abs(wind)));
    float3 wiggled = wiggle(p, amount, 8.0, 0.5, 0.66, red(p), root, wiggleSeed(root + p.camera), 0.75);
    float3 shimmered = (length(wind) * 2.0 + 1.0) * shimmerAt(p, 0.5, 0.5, 0.5);
    return moved(offset + upright * (wiggled + shimmered) * red(p), p.normal);
}

FoliageMove tree(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    TreeAir a;
    a.wind = windAt(air, p.position).xy + prevailingWindAt(air, p.position);
    a.windAtPivot = windAt(air, pivot).xy + prevailingWindAt(air, pivot);
    a.bubbles = bubblesAt(air, p.position);
    // The plant's scale along its x axis, and a seed from where it stands.
    float scale = length(float3(p.model[0][0], p.model[1][0], p.model[2][0]));
    float3 standing = pivot + p.camera;
    float seed = frac(sin(dot(floor(standing.xz * 10.0), float2(12.9898, 78.233))) * 43758.5453);
    float windMask = f.windMaskBlue > 0.5 ? p.color.b : 1.0;
    float3 offset = treeMotion(p.position, pivot, scale, red(p), windMask, seed, a, treeTuning(air.prevailingWind.direction), p.time);
    if (f.axisScaling > 0.5) {
        float3 scales = float3(scale, length(float3(p.model[0][1], p.model[1][1], p.model[2][1])), length(float3(p.model[0][2], p.model[1][2], p.model[2][2])));
        offset *= scales / scale;
    }
    return moved(offset, p.normal);
}

FoliageMove fallenLeaves(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 leaf = p.part(f.partScale, 0.0);
    float4 trample = trampleAt(air, leaf);
    float4 wind = windAt(air, p.position);
    float speed = length(wind.xy);
    float3 lifted = (shimmerAt(p, 0.25, 1.0, 1.0) + float3(0.0, 0.15, 0.0) * speed) * clamp(speed, 0.1, 1.0);
    float2 displaced = clamp(wind.zw, -1.0, 1.0);
    float2 carried = sign(displaced) * (1.0 - pow(1.0 - abs(displaced), 2.0)) * 0.5;
    float2 kicked = trample.xy * 0.25 + carried;
    return moved(lifted + float3(kicked.x, 0.0, kicked.y), p.normal);
}

FoliageMove grass(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 root = p.part(f.partScale, 0.0);
    FoliageWater water = waterAt(air, root);
    float4 trample = trampleAt(air, root);
    float2 pressed = trample.xy * 0.8;
    float2 trampled = (1.0 - (1.0 - red(p)) * 0.5) * pressed * 1.5;
    float2 blown = (windAt(air, root).xy + prevailingWindAt(air, p.position)) * localHeightMask(p, 1.0);
    FoliageMove b = bend(water.tilt * 0.1 + (trampled + blown), 90.0, 1.0, root, p.position, p.normal);
    float amount = length(abs(trample.zw) + (water.disturbance + abs(blown)));
    float3 shiver = wiggle(p, amount, 8.0, 2.0, 0.5, red(p), root, wiggleSeed(root + p.camera), 0.75);
    b.offset += (1.0 - saturate(length(pressed))) * shiver * red(p);
    return b;
}

FoliageMove bush(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    float2 prevailing = prevailingWindAt(air, p.position);
    float2 wind = windAt(air, pivot).xy + prevailing;
    float4 bubbles = bubblesAt(air, pivot);
    float rocking = length(abs(wind / 2.0) + abs(bubbles.zw));
    float leaves = invertedPower(red(p), 2.0);
    float3 rocked = wiggle(p, rocking, 8.0, 0.66, 0.4, leaves, pivot, wiggleSeed(pivot + p.camera), 0.75);
    FoliageMove b = bend(wind + towardsZero(bubbles.xy, 0.2) + bubbles.zw, 33.0, stiffness(p, f.scaleFactor), pivot, p.position, p.normal);
    float3 whole = (rocked + b.offset) * saturate(heightMask(p, 1.0));
    // A bush's leaves grow from its stems, at their own height.
    FoliagePart leaf = stemOf(p, f.partScale, p.local.y, 0.75);
    float3 tip = whole + leaf.tip;
    float2 tipWind = prevailing + windAt(air, tip).xy;
    float4 tipBubbles = bubblesAt(air, tip);
    float3 turned = turnOnStem(p, tipWind + (tipBubbles.xy + tipBubbles.zw), 45.0, leaf.direction, leaf.root);
    float flutter = length(abs(tipBubbles.zw) * 1.5 + abs(tipWind * 0.5)) + rocking;
    float3 fluttered = wiggle(p, flutter, 12.5, 0.66, 0.5, leaf.gradient, leaf.root, leaf.seed, 0.75);
    float3 offset = whole + leaves * (turned + fluttered);
    float4 pressing = bubblesAt(air, offset + leaf.tip);
    float down = saturate((length(abs(pressing.xy) + abs(pressing.zw)) - 0.33) * 1.75);
    offset += leaves * pressDown(p, leaf.root, leaf.direction, down);
    return moved(keepAbove(p, offset, pivot.y), b.normal);
}

FoliageMove flowers(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 pivot = p.pivot();
    float2 prevailing = prevailingWindAt(air, p.position);
    float k = stiffness(p, f.scaleFactor);
    // Flowers grow from the ground.
    FoliagePart flower = stemOf(p, f.partScale, 0.0, 0.75);
    float4 trample = trampleAt(air, flower.root);
    float3 tip = flower.tip + bend(trample.xy, 90.0, k, flower.root, flower.tip, p.normal).offset;
    float2 wind = (windAt(air, tip).xy + prevailing) * 0.5;
    float4 bubbles = bubblesAt(air, tip);
    float2 swing = bubbles.zw / 4.0;
    float2 bent = wind + (trample.xy + (towardsZero(bubbles.xy, 0.1) / 2.0 + swing) + trample.zw);
    FoliageMove b = bend(bent, 90.0, k, flower.root, p.position, p.normal);
    float height = heightMask(p, 0.69);
    float stiff = 1.0 - saturate(length(trample.xy)) * 0.69;
    FoliageWater water = waterAt(air, tip);
    float amount = saturate(length(water.disturbance * 0.25 + (wind + (trample.zw + swing))));
    float mask = red(p) + cylinderMask(p, 0.0, 0.5);
    float3 rocked = wiggle(p, amount, 12.5, 1.0, 0.66, mask, flower.root, wiggleSeed(flower.root + p.camera), 0.75);
    float3 swayed = b.offset * invertedPower(height, 2.0) + height * (stiff * rocked);
    float2 pushing = (windAt(air, p.position).xy + prevailing) * 0.5;
    float3 offset = swayed + push(p, pushing, 0.0, 0.25) * (red(p) * red(p));
    return moved(keepAbove(p, offset, pivot.y), p.normal);
}

FoliageMove stems(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float bending = p.color.g;
    // Stems grow from the ground.
    FoliagePart stem = stemOf(p, f.partScale, 0.0, 0.75);
    float4 trample = trampleAt(air, lerp(stem.tip, stem.root, bending));
    float2 pressed = trample.xy + trample.zw;
    float3 tip = stem.tip + bend(pressed * bending, 80.0, 1.0, stem.root, stem.tip, p.normal).offset;
    float2 wind = windAt(air, tip).xy + prevailingWindAt(air, p.position);
    float2 blown = pressed + wind;
    float3 turned = turnOnStem(p, (1.0 - bending) * blown, 66.0, stem.direction, stem.root);
    float4 bubbles = bubblesAt(air, tip);
    // The rocking's amount is one number: the first of these.
    float2 shake = (abs(bubbles.zw) + abs(trample.zw)) + abs(wind);
    float3 rocked = wiggle(p, shake.x, 12.5, 2.0, 0.66, red(p), stem.root, wiggleSeed(stem.root + p.camera), 0.75);
    FoliageMove b = bend((blown + (bubbles.xy + bubbles.zw) / 2.0) * bending, 80.0, 1.0, stem.root, p.position, p.normal);
    return moved((turned + rocked) * invertedPower(red(p), 3.0) + b.offset, p.normal);
}

FoliageMove rosette(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float3 root = p.part(f.partScale, 0.0);
    float4 trample = trampleAt(air, root);
    float2 shoved = (trample.xy + trample.zw) * 0.02;
    float squish = saturate(length(trample.xy * 2.0));
    float amount = saturate(length(abs(trample.zw * 4.0) + abs(windAt(air, p.position).xy + prevailingWindAt(air, p.position))));
    float3 jiggled = jiggle(p, amount, 0.05, 1.0, 0.66, 0.25, red(p), frac(p.uv2.x + p.uv2.y), 0.75, p.pivot());
    return moved(float3(shoved.x, 0.0, shoved.y) + (squash(p, squish) + (1.0 - squish * 0.9) * (jiggled * red(p))), p.normal);
}

FoliageMove fronds(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    bool twice = f.doubleSample > 0.5;
    FoliagePart frond = frondOf(p, f.partScale, 0.75);
    FoliagePart middle = frondOf(p, f.partScale, 0.4);
    float4 far = bubblesAt(air, frond.tip);
    float4 near = bubblesAt(air, middle.tip);
    float2 field = twice ? far.xy + near.xy : far.xy;
    float2 swing = twice ? far.zw + near.zw : far.zw;
    float2 shoved = towardsZero(field, 0.15) + swing / 2.0;
    float2 farWind = windAt(air, frond.tip).xy;
    float2 wind = twice ? (farWind + windAt(air, middle.tip).xy) / 2.0 : farWind;
    float2 blown = towardsZero(wind, 0.1) + prevailingWindAt(air, p.position);
    float3 turned = turnOnStem(p, shoved + blown * 2.0, 50.0, frond.direction, frond.root);
    float4 base = bubblesAt(air, frondOf(p, f.partScale, 0.25).tip);
    float amount = saturate(length(abs(swing) + abs(blown)) + saturate((length(base.zw) - 0.25) * 1.33));
    float3 rocked = wiggle(p, amount, 12.5, 0.5, 0.45, red(p), frond.root, frond.seed, 0.75);
    float flat = saturate((length(abs(base.xy) + abs(base.zw)) - 0.25) * 1.33);
    float3 swayed = (turned + rocked * (1.0 - flat * 0.8)) * invertedPower(red(p), 2.0);
    return moved(keepAbove(p, swayed + squash(p, flat), p.pivot().y), p.normal);
}

FoliageMove clumps(FoliageParameters f, GrassBlades air, FoliagePoint p) {
    float k = stiffness(p, f.scaleFactor);
    // Stems grow from the ground.
    FoliagePart stem = stemOf(p, f.partScale, 0.0, 0.75);
    float4 trample = trampleAt(air, stem.root);
    float3 tip = stem.tip + bend(trample.xy, 66.0, k, stem.root, stem.tip, p.normal).offset;
    float2 wind = (windAt(air, tip).xy + prevailingWindAt(air, p.position)) / 2.0;
    float4 bubbles = bubblesAt(air, tip);
    FoliageMove b = bend(wind + (trample.xy + (bubbles.xy + bubbles.zw)), 66.0, k, stem.root, p.position, p.normal);
    float height = heightMask(p, 0.73);
    float3 bent = b.offset * invertedPower(height, 2.0);
    FoliageWater water = waterAt(air, tip);
    float amount = saturate(length(water.disturbance * 0.25 + (abs(wind) + (abs(bubbles.zw) + abs(trample.zw)) / 2.0)));
    float mask = red(p) + cylinderMask(p, 0.0, 0.5);
    float3 rocked = wiggle(p, amount, 9.0, 1.0, 0.66, mask, stem.root, wiggleSeed(stem.root + p.camera), 0.75);
    float4 here = bubblesAt(air, p.position);
    float2 pushing = prevailingWindAt(air, p.position) + windAt(air, p.position).xy + (here.xy + here.zw) / 2.0;
    float3 pushed = push(p, pushing, saturate(length(here.xy + here.zw)), 0.25);
    return moved(bent + height * rocked + pushed * (red(p) * red(p)), b.normal);
}

/// A pivot-painted plant's table, as the material binds it: `pivotMap`, two texels an element (IPivotTable). Built-in
/// black, an empty table, where the material names none: every vertex then a root of no extent, which nothing bends.
public struct PivotMap : IPivotTable {
    public Texture2D<float4> map;

    public uint2 size() {
        uint width;
        uint height;
        map.GetDimensions(width, height);
        return uint2(width, height);
    }

    public float4 texel(uint2 at) { return map.Load(int3(int2(at), 0)); }
};

/// The chain of [table]'s elements that bend [p], in the world (camera-relative), and how many: the plant's own space
/// turned, scaled and moved as the plant is, each extent scaled as its axis is.
uint pivotChainAt(PivotMap table, FoliagePoint p, out PivotElement chain[PIVOT_LEVELS]) {
    uint levels = pivotChain(table, pivotIndex(table, p.uv1), chain);
    for (uint k = 0; k < levels; k++) {
        float3 axis = p.toWorldVector(chain[k].axis);
        float stretch = length(axis);
        chain[k].pivot = p.toWorld(chain[k].pivot);
        chain[k].axis = stretch > 1e-6 ? axis / stretch : float3(0.0, 0.0, 0.0);
        chain[k].extent *= stretch;
    }
    return levels;
}

/// A pivot-painted plant: each element of its chain turns about its pivot towards the wind and away from bodies'
/// pushes, as foliage_motion's bendPivotChain turns them. The wind and the push are read at the plant's root element,
/// so every part of it bends in the same air and nothing comes apart.
FoliageMove pivots(FoliageParameters f, GrassBlades air, FoliagePoint p, PivotMap table) {
    PivotElement chain[PIVOT_LEVELS];
    uint levels = pivotChainAt(table, p, chain);
    if (levels == 0) return moved(float3(0.0, 0.0, 0.0), p.normal);
    float3 root = chain[levels - 1].pivot;
    float2 wind = (windAt(air, root).xy + prevailingWindAt(air, root)) * LOCAL_WIND_SCALE;
    float4 bubbles = bubblesAt(air, root);
    FoliageTuning tuning = { f.pivotTrunkSway, f.pivotBranchBend, f.pivotPush, f.pivotFlutter };
    float3 bent = bendPivotChain(p.position, chain, levels, wind, bubbles.xy + bubbles.zw, p.time, wiggleSeed(root + p.camera), tuning);
    return moved(bent - p.position, p.normal);
}

/// One motion alone, to show it.
FoliageMove alone(FoliageParameters f, GrassBlades air, FoliagePoint p, uint motion) {
    float3 pivot = p.pivot();
    if (motion == FOLIAGE_BEND) {
        float4 bubbles = bubblesAt(air, pivot);
        FoliageMove b = bend(bubbles.xy + bubbles.zw + windAt(air, pivot).xy, 45.0, stiffness(p, f.scaleFactor), pivot, p.position, p.normal);
        return moved(b.offset * saturate(p.position.y - pivot.y), p.normal);
    }
    if (motion == FOLIAGE_PUSH) {
        float4 bubbles = bubblesAt(air, p.position);
        float3 pushed = push(p, bubbles.xy + bubbles.zw + windAt(air, p.position).xy, length(bubbles.xy), 0.15);
        return moved(pushed * cylinderMask(p, 0.02, 0.5), p.normal);
    }
    if (motion == FOLIAGE_SQUASH) {
        float mask = length(bubblesAt(air, p.position).xy / 2.0 + trampleAt(air, p.position).xy);
        return moved(squash(p, mask), p.normal);
    }
    float3 at = motion == FOLIAGE_JIGGLE_HERE ? p.position : pivot;
    float amount = length(bubblesAt(air, at).zw + windAt(air, at).xy);
    float mask = cylinderMask(p, 0.02, 0.25);
    if (motion == FOLIAGE_WIGGLE) return moved(wiggle(p, amount, 12.5, 0.5, 0.66, mask, pivot, wiggleSeed(pivot + p.camera), 0.75), p.normal);
    return moved(jiggle(p, amount, 0.05, 1.0, 0.66, 0.25, mask, jiggleSeed(pivot + p.camera), 0.75, pivot), p.normal);
}

/// How point [p] of a plant drawn with the foliage material [f] moves in [air].
public FoliageMove foliageMove(FoliageParameters f, GrassBlades air, FoliagePoint p, PivotMap table) {
    uint motion = uint(f.motion + 0.5);
    switch (motion) {
    case FOLIAGE_SAPLING: return sapling(f, air, p);
    case FOLIAGE_REEDS: return reeds(f, air, p);
    case FOLIAGE_FERN: return fern(f, air, p);
    case FOLIAGE_BLADES: return blades(f, air, p);
    case FOLIAGE_TREE: return tree(f, air, p);
    case FOLIAGE_FALLEN_LEAVES: return fallenLeaves(f, air, p);
    case FOLIAGE_GRASS: return grass(f, air, p);
    case FOLIAGE_BUSH: return bush(f, air, p);
    case FOLIAGE_FLOWERS: return flowers(f, air, p);
    case FOLIAGE_STEMS: return stems(f, air, p);
    case FOLIAGE_ROSETTE: return rosette(f, air, p);
    case FOLIAGE_FRONDS: return fronds(f, air, p);
    case FOLIAGE_CLUMPS: return clumps(f, air, p);
    case FOLIAGE_PIVOTS: return pivots(f, air, p, table);
    case FOLIAGE_BEND:
    case FOLIAGE_JIGGLE:
    case FOLIAGE_JIGGLE_HERE:
    case FOLIAGE_WIGGLE:
    case FOLIAGE_PUSH:
    case FOLIAGE_SQUASH:
        return alone(f, air, p, motion);
    default: return moved(float3(0.0, 0.0, 0.0), p.normal);
    }
}

/// An offset in metres as a colour: Unreal's axes (x, y across, z up) in centimetres, about a grey.
float3 offsetColour(float3 offset, float scale, float bias) {
    return float3(offset.x, offset.z, offset.y) * scale + bias;
}

/// What moves [p], as each plant shape shows it: SHOW_MOTION's colour.
public float3 foliageMotionColour(FoliageParameters f, GrassBlades air, FoliagePoint p, PivotMap table) {
    uint motion = uint(f.motion + 0.5);
    float3 pivot = p.pivot();
    switch (motion) {
    case FOLIAGE_SAPLING: return (float3(saplingBend(air, p), 0.0) + 1.0) / 2.0;
    case FOLIAGE_REEDS: return (float3(reedsSeen(air, p), 0.0) + 1.0) / 2.0 * 1.5;
    case FOLIAGE_FERN: return offsetColour(fern(f, air, p).offset, 1.0, 0.5) * red(p);
    case FOLIAGE_BLADES: return (p.color.b * 0.1 + 1.0) * float3((bladesSeen(f, air, p) + 1.0) / 2.0, 0.5);
    case FOLIAGE_TREE: {
        float low = 1.0 - saturate((p.position.y - pivot.y) / 5.0);
        return (float3(windAt(air, p.position).xy * low, 0.0) + 1.5) / 2.0;
    }
    case FOLIAGE_FALLEN_LEAVES: return (float3(trampleAt(air, p.part(f.partScale, 0.0)).xy, 0.0) + 1.5) / 2.0;
    case FOLIAGE_GRASS: return float3((safeNormalize(p.uv2) + 1.0) / 2.0 * (red(p) * 3.0), 0.0);
    case FOLIAGE_BUSH: return float3(0.7, 0.7, 0.7);
    case FOLIAGE_FLOWERS: return float3((safeNormalize(p.uv2) + 1.0) / 2.0 * red(p), 0.0);
    case FOLIAGE_STEMS: return float3((stemOf(p, f.partScale, 0.0, 0.75).direction.xz + 1.0) / 2.0 * red(p), 0.0);
    case FOLIAGE_ROSETTE: return float3(frondOf(p, f.partScale, 0.75).direction.xz * red(p), 0.0);
    case FOLIAGE_FRONDS: return float3(red(p) * ((frondOf(p, f.partScale, 0.75).direction.xz + 1.0) / 2.0), 0.0);
    case FOLIAGE_CLUMPS: return float3((stemOf(p, f.partScale, 0.0, 0.75).direction.xz + 1.0) / 2.0 * red(p), 0.0);
    case FOLIAGE_PIVOTS: {
        // Each element's own colour, from its index, darker the deeper it lies.
        PivotElement chain[PIVOT_LEVELS];
        uint levels = pivotChainAt(table, p, chain);
        uint index = pivotIndex(table, p.uv1);
        float3 hue = frac(float(index) * float3(0.618034, 0.414214, 0.732051)) * 0.8 + 0.2;
        return hue / max(float(levels), 1.0);
    }
    case FOLIAGE_BEND:
    case FOLIAGE_JIGGLE:
    case FOLIAGE_JIGGLE_HERE:
    case FOLIAGE_WIGGLE:
    case FOLIAGE_PUSH:
    case FOLIAGE_SQUASH:
        return offsetColour(alone(f, air, p, motion).offset, 5.0, 0.5);
    default: return float3(0.5, 0.5, 0.5);
    }
}
