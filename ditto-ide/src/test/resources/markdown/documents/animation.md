# Animation design

How moonshine animates characters and creatures, and why. The [specification](moonshine-specification.md#animation)
asks for parity with Epic's Game Animation Sample (motion-matched locomotion shared through runtime retargeting),
inertialised blending, retargeting across every creature skeleton, foot IK on deformed ground, spring chains, and
animation logic as plain Kotlin. What the flagship's reference project does is in
[reference/game-animation-sample.md](reference/game-animation-sample.md).

Everything below lives in `moonshine-animation` (common code), with the command line in `moonshine-animation-tools`.
Per-frame work allocates nothing: poses are flat float arrays, and each system keeps its scratch.

## Skeletons, poses and clips

- **Skeleton:** bones in parent-first order (`Skeleton.build` sorts any list), names, a local rest pose and its model
  space form. Model space is glTF's: y up, the character facing +z, metres.
- **Pose:** translation, rotation and scale per bone in three float arrays. `Pose.blend` (normalised lerp, shorter
  arc), masked blends, and additive differences (`p · b⁻¹` applied as `d' · p`).
- **Clip:** local poses at a fixed rate; components that never change are stored once, the rest frame by frame, so
  sampling reads two contiguous blocks. Curves, events and ranges ride along. Clips and blend spaces are shared by
  every character playing them and write nothing of their own as they sample (a compressed clip decodes straight
  into the pose, a blend space blends in a `BlendScratch` its user owns), so any number of threads sample them at
  once; animators, matchers and retargeters belong to one character each.
- **Compression**, as Unreal's ACL does it: `AnimationClip.compressed` quantises each varying track (a bone's
  translation, rotation as x, y, z with w rebuilt, or scale) to its own range and as few bits as keep every bone,
  and every point 3 cm from one, within a tolerance in object space (0.1 mm by default) at every frame and halfway
  between. Each track starts from its share of the tolerance along the deepest chain below it, the whole skeleton is
  measured, and tracks then give up bits while it stays within. The tools write clips compressed (clip files version
  2; version 1 still reads): the sample's 710 clips go from 116 MB to 49 MB, and sampling them costs no more.
- **Root motion** is extracted at build time as M(t), how the root moved since the first frame in its own frame, from
  a root bone (Unreal style) or the hips projected to the ground (for rigs with no root of their own), so the motion
  between two times is the root's own wherever the take started. Every sampled pose keeps the root where the reference
  pose has it, as Unreal's default root lock does: clips cut from a longer take (the Game Animation Sample's jumps start
  metres from the origin) draw on their character, not where the take put them. The root takes the lock itself, under
  its ancestors as authored (a glTF scene's root node above Unreal's root), so blending bones at their own rates keeps
  it. `rootMotionDelta` composes whole cycles of looping clips exactly, forwards or backwards; `sampleWithRootMotion`
  puts the take's root back. Clip files keep the lock from version 4; earlier clips keep the first frame's root.
- **Mirroring:** `MirrorTable` pairs bones by side (`thigh_l`/`thigh_r`, `l_hand`, `hand.L`, Mixamo's `LeftArm`)
  and mirrors poses, root motion and whole clips across the character's left-right axis, as Unreal's mirror data
  tables do: each bone takes its counterpart's motion reflected and corrected for the two bones' rest orientations,
  so rigs whose left and right bones point their axes differently mirror exactly. Mirrored clips swap their curves
  and events by side; the `database` tool's `--mirror` adds them to pose databases, so a creature's left turn
  gives it a right turn too.
- **Skinning:** `SkinBinding.jointMatrices` writes `global · inverseBind` as 3 × 4 rows per joint. Globals are full
  matrix products, so non-uniform scales shear exactly as authored (bone composition elsewhere is the usual
  translation-rotation-scale form, exact for uniform scale).
- **GPU skinning** (`moonshine-animation-render`): a skinned mesh keeps its bind pose in the renderer's 48-byte vertex
  (tangents, colour and three texture coordinate sets included, sections by material slot) beside a 48-byte skin
  record of up to 12 influences, weights quantised to 16 bits that sum to exactly one. A compute pass skins each
  character once a frame into a skin cache of the renderer's deformed geometry stream: 20 bytes a vertex, position,
  normal and tangent packed as a mesh's own. Colours and texture coordinates never change, so passes read them from
  the level's own vertices, where each instance's record says they lie (render/mesh.slang's `loadVertex`). The
  renderer's shadow program and any mesh material read both as they read static meshes, so a section whose slot has a
  `MeshMaterial` (a creature material)
  draws with it (a translucent one in the translucent pass, far to near, refracting the scene behind), and last
  frame's cache gives limbs their own motion vectors. Instances keep their place in the cache
  from frame to frame. Instances are culled per pass: one outside the view draws only into the shadow cascades it
  reaches (casters smaller than 1% of a cascade are skipped, as Unreal's `r.Shadow.RadiusThreshold` does), and one
  no pass sees is neither skinned nor kept in the cache. Each mesh has levels of detail from the renderer's
  `MeshLods` (a quarter of the triangles each), every kept vertex keeping its joints and weights; an instance skins
  one level a frame, which every pass draws: about a triangle a pixel of its bounds in the view, or out of view a
  triangle four texels of the finest cascade it reaches. Where its shadows need a coarser level than the view (at a
  screen's resolution, most creatures near the camera), it skins that level too, at a place of its own with a record
  of its own, and its shadows draw from it, as static meshes keep shadow levels of their own: on the showcase at
  3840 × 2160 the creatures' shadows went from 0.83 to 0.28 ms (crowd camera) and 0.52 to 0.31 ms (overview). The
  cache grows to what the instances drawn need; an environment that knows its crowd reserves it up front
  (`initialVertexCapacity`), so it is placed in video memory before other assets fill it.
- **Batched draws:** the meshes `CharacterMeshes` makes lie in one `SkinnedArena`: blocks of GPU memory, each one
  buffer holding many levels' vertices, skin records and indices at places of their own. Blocks never move or grow (a
  level that fits in none takes a new block, twice the last up to 64 MB, within every GPU's storage buffer range), so
  adding a mesh never waits for the GPU and nothing bound to a block changes. A new block is made on the cooking
  threads (`SkinnedArena.reserve`), since taking GPU memory from the driver can take a second when it is short: the
  mesh that needs it waits, `CharacterMeshes.loading` saying so, never the thread that draws. Each pass gathers its draws by pipeline,
  bindings and index buffer, the bindings reading a block as the levels' attributes: every set goes up as one indirect
  draw (`vkCmdDrawIndexedIndirect` with a draw count), each draw naming its instance as its first instance. A crowd of
  creatures sharing a material is one draw call a pass for each block its meshes lie in. Translucent sections still
  draw one by one, far to near; a GPU without multi-draw indirect draws each one directly.
- **Cooked characters and clips:** with `AnimationCooks` installed in its world (the editor's project cache, a game's
  shipped cooks; `CookedAssets.animationCooks()` makes one), the `AnimationLibrary` reads a character from its cook
  (`CharacterFiles`: skeleton, skins and each skinned mesh's origin, skin and material, a few kilobytes) and a clip
  from its cook (its first animation as a moonshine clip file, compressed within 0.1 mm), never parsing the model
  again. A cooked clip says what of each bone its animation moved, so it reads onto any skeleton by bone name
  (`AnimationFiles.readClipOnto`) exactly as the glTF clip would import there: the rest keep that skeleton's rest pose.
  An export ships these cooks and no animating model's file.
- **Cooked skinned meshes:** a `SkinnedMesh` takes a `SkinnedMeshSource`, built in memory from `SkinnedMeshData` or a
  `CookedSkinnedMesh`, which follows the renderer's `CookedMesh`: a header (highest joint, bounding sphere, each
  level's sizes, skin blocks and sections), then each level's packed vertices, skin records and indices, so loading
  is a copy. `SkinnedMeshFiles.cooked` cooks a model's skinned mesh into a cache once, keyed by the file and both
  formats' versions. The flagship's 120 creature meshes load in 1.6 s cooked against 23 s welding and building their
  levels each time. In a world with the renderer's `CookedAssets` (the editor's project cache, a game's packed data),
  `CharacterHost` draws each character mesh from its cooked copy, kept by its asset, origin and `COOK_VERSION`; a
  character's meshes read their triangles only when something asks for them, such as the editor's picking, and a
  thread that must not wait on files asks `CharacterMesh.dataOrNull`, which reads them on the animation loading
  threads. A cooked character keeps each mesh's joint boxes (`SkinnedMeshData.jointBounds`: each joint's box round
  the vertices it moves, in bind space), which bound the mesh in any pose without its triangles, as Godot's bone boxes
  do. Welding is a single pass through an open-addressed table: 600,000 vertices weld in about a fifth of a second.

## glTF in, moonshine files out

`moonshine-gltf` reads `.gltf` and `.glb` (every accessor layout, sparse included) and writes them. The animation
import builds one skeleton from every skin's joints and all their ancestors, keeps inverse bind matrices, and
resamples animations at the asset's key rate, evaluating STEP, LINEAR (slerp for rotations) and CUBICSPLINE exactly.
`AnimationFiles` writes moonshine's own skeleton, clip and pose database files, bit-exact on reading back, so games
load assets without parsing or measuring.

Assets exported from Unreal arrive with the root locked: its glTF exporter drops root motion. The tools fold each
clip's raw root track back in, converting Unreal's axes the exporter's way (Unreal (x, y, z) cm is glTF (x, z, y) m;
rotations (−x, −z, −y, w)).

## FBX in

`moonshine-fbx` reads FBX 7 files (FBX 2011 and newer, binary or ASCII, zlib-compressed arrays included, in plain
Kotlin for every platform) and converts them to glTF documents, so everything that takes glTF takes FBX:
`ModelFiles.read` tells the formats apart by their contents, and characters, clips and static meshes load from
either. What comes across:

- **Transforms** as the FBX SDK evaluates them: translation, rotation and scaling offsets and pivots, pre- and
  post-rotation (when `RotationActive`), all six rotation orders, the three inherit types (RSrs, RrSs and Maya's
  segment-scale-compensating Rrs) and geometric transforms, which move only their mesh.
- **Axes and units** move to glTF's frame (Y up, metres, facing +Z) by a change of basis on every transform, K·M·K⁻¹,
  not a rotation on the roots, so skeletons keep their shape: Unreal's FBX exports come out exactly as its glTF
  exports do. Left-handed files are mirrored with their triangles rewound.
- **Meshes** triangulated (concave polygons by ear clipping, convex ones fanned as the SDK does), with normals,
  tangents, three UV sets (V flipped to glTF's origin) and vertex colours, welded where corners match exactly and
  split into a primitive per material. Materials are told apart by name as Unreal does: one name on several meshes is
  one material, several materials of one name on one mesh are `name`, `name_ncl1_1`... Of a LOD group (a `LodGroup`
  node, or siblings named `LOD0_Rock`, `LOD1_Rock`) only the first level imports.
- **Skins** keep their bind matrices (the clusters' `TransformLink`, then bind poses), and the skeleton's rest pose
  is the bind pose, as Unreal's importer makes it; up to twelve influences a vertex, strongest kept.
- **Animation stacks** become clips over the span the stack declares, sampled at the file's frame rate, or higher
  when keys fall between its frames (unlike Unreal's importer, never lower, so sparse cubic keys keep their shape).
  Curves evaluate as the SDK does: constant, constant-next, linear, cubic with the stored slopes, weighted tangents
  (a Bézier solved in time) and TCB.

Blend shapes, cameras, lights, animation layers after the first and textures stay behind, and the conversion names
what it left out. `FbxSamplesTest` (`-Pmoonshine.fbx.samples=<UE>/Engine/Content/FbxEditorAutomation`) converts
Unreal's own importer test files and checks the expectations of Unreal's test plans beside them: section, material,
triangle and vertex counts, material names, bone counts and positions, and clip lengths, 156 of them, all holding.

## Motion matching

- **Schema:** feature channels measured in the character's frame: trajectory position, velocity (or its direction)
  and facing at times ahead or behind, and bone position (optionally relative to another bone), velocity (character
  space or world) and heading. Channels carry weights and normalisation groups. `MotionSchema.gameAnimationSample()`
  is the sample's default schema.
- **Database:** clips sampled at the schema's rate offline; trajectories beyond a one-shot clip's ends carry on with
  the motion of its last moments. Features are divided by each group's spread and scaled by √weight, so a pose's
  cost is a squared distance plus biases. Normalisation sets share spreads across databases so their costs compare.
- **Search** is exact and fast: poses sit in blocks of 16 and 64 consecutive frames with bounding boxes, and a block
  is skipped only when its box (plus its least bias) cannot beat the best pose so far. Tests hold it to brute force.
- **MotionMatcher** keeps the continuing pose when it still wins (with the continuing-pose bias) and lies inside its
  entry's range (or its clip loops), as Unreal's continuing pose has no index outside it; never jumps within a clip
  marked not to reselect or to poses chosen moments ago, matches play rate to the trajectory within a range, and on
  a jump blends inertially or on a blend stack (`MotionMatchingSettings.blending`).
- **Inertialisation** keeps the jump's offset (and velocity difference) per bone and decays it as a critically
  damped spring, evaluating only the new clip; successive jumps fold into one offset.
- **Blend stack**, as the sample's motion matching node blends: each jump pushes the new clip, which fades in over
  0.5 s (smoothstep) while the clips beneath keep playing; deeper blends finish 1.1 times faster per level, a jump
  within 0.03 s of the last replaces it, and past four active blends the oldest fold into a still pose. Root motion
  is weighted by how much of each clip shows; unlike Unreal's, a still pose's share goes to the clips still playing
  instead of slowing the character.
- **Blend profiles** scale each bone's half-life or blend time. `BlendProfiles.fastFeetAndRoot` derives the sample's
  `FastFeet+Root_Weight` for any creature from its rig: the root ten times as fast as the body, the legs (with their
  twist bones and IK foot bones) one and a half times as fast; on the mannequin it names the same eighteen bones.
- **Trajectory:** `LocomotionModel` integrates Unreal's character movement (on the ground: friction steering
  velocity to the input, acceleration to a speed limit scaled by stick deflection, braking by friction and
  deceleration, a turn-rate limit (or turning at once, as Unreal's rotation rate of −1 does); in the air: gravity, a quarter air control and no braking, the fall moving by its
  average speed as Unreal integrates it) at a fixed sub-step. The same steps move the character and predict its
  trajectory, so the two always agree, a jump's arc included. `CharacterLocomotion.jump()` jumps; it falls off ledges
  taller than a step, lands on the `Ground` and reports landings (`onLanded`, `sinceLanded`) for choosers and sounds.
  Where the world has `Obstacles` (its colliders: walls, rocks, props), its capsule (`capsuleRadius`, `capsuleHeight`,
  the sample's 0.3 m and 1.72 m) moves through them as Unreal's character movement does: on the ground it lifts a
  step, moves across sliding along walls, and settles onto the floor within a step beneath, so it climbs kerbs and
  stairs, steps down off them and crosses the seams between pieces of a floor without catching on them, never faster
  than it meant to move; it slides off steep faces it cannot stand on; falling, what it meets takes the speed it
  pushed into it and a walkable top lands it. Where the world has `Pushables` (physics' dynamic bodies), its capsule
  pushes the balls and crates it walks into aside (`pushesBodies`), as Unreal's characters shove physics objects, and
  they never stop it; its feet stand on obstacles' tops as on the ground (`FootPlacement` drops a small ball onto
  `Obstacles` beneath each foot). `ThirdPersonCamera` comes in front of obstacles between it and its target.
  It counts its jumps and landings (`JumpsAndLandings`, in `moonshine.world`), which the environment's `JumpGusts`
  watches to blow a burst of air down at the feet as it leaves the ground and lands, as the reference's character
  pulses its wind: 40 cm at strength 15 and 80 cm at strength 50, 4 m/s down for 0.2 s.
- **Choosing databases is plain Kotlin:** `CharacterLocomotion.chooser` returns the databases to search each frame
  (`MotionSet.database(name)` finds them by name), and `InterruptMode` says whether a change of databases drops the
  playing pose. A chooser reads what plays (`CharacterLocomotion.database`, as the sample's reads its database's tags
  to know a pivot plays) and how far the shown root turns from the character (`Animator.rootYawOffset`, by which the
  sample turns in place and spins).

### Motion sets

A motion set (`.motionset`, `MotionSetFile`) is the asset a `CharacterLocomotion` walks with: Unreal's pose search
schemas, databases and normalisation set in one diff-friendly text file. It names a skeleton, defines schemas (their
channels, each written only where it differs from its default) and databases, each a list of clips by asset id with
Unreal's per-entry settings: a sampling range (`from`, `to`), `disableReselection`, a cost bias, and whether the clip
goes in as it is, mirrored left for right, or both. Databases carry the continuing-pose and looping cost biases. The
sample's import narrows each clip that does not loop by its database's exclusion (Unreal's
`ExcludeFromDatabaseParameters`, by default all but the last 0.3 s), as Unreal indexes it, so a start leaves for the
loop before its last frames rather than blending in from a pose frozen at its end.

A clip's pose search ranges (`PoseSearchRanges`: clip ranges named as Unreal's pose search notify states, which the
import takes from the bridge's sidecar beside each exported clip) shape its poses as Unreal's index does: excluded
spans are out of the database (never chosen, and a playing clip stops continuing there), blocked spans continue but
are never jumped to (a start can only be entered in its first moments), and cost ranges set a pose's bias or the
continuing bias while the clip plays through them. A range carries a value for these (clip format 5).

The databases build as the set loads (`MotionSet.build`), so there is no build step and nothing derived to keep: the
sample's 710 clips (79 200 poses) measure in a quarter of a second. Databases measured with one schema share a
normalisation set, as the sample's do; mirrored clips come from the skeleton's `MirrorTable`; a range written for a
longer take of a clip keeps within the clip; a database with no clips yet is left out. Databases built beforehand by
the tools (`.posedb`) can join a set with `prebuilt` lines, and version 1 sets, which held only those, still read.
`AnimationLibrary.forget` lets go of an edited asset and everything built from it, so the editor rebuilds a set as it
changes.

The tools' `gasp` command rebuilds the sample's 50 databases from its exported schemas, databases and normalisation
sets and walks a character through idle, start, run, jump, landing, turn and stop with the sample's chooser written as
Kotlin: in the air it plays the sample's jump take-offs and flights, then its light run landings. With `--into
<project>` it puts the sample into a moonshine project as assets the editor edits: the character (`--mesh`), every
clip, and a motion set for each of the sample's normalisation sets (`PSN_Dense_All.motionset`), its schemas and
databases defined as Unreal's are and named as Unreal names them, so a chooser written for the sample finds them.
Written again, the assets keep their ids. `unreal-motion --into` does the same straight from an Unreal project.

## Retargeting

`RetargetRig.auto` finds a skeleton's pelvis and chains from bone names (spine, neck, head, tail, clavicle, arm, leg,
wing, fingers; left and right; front and back legs), falling back on the hierarchy and rest pose. Spines, necks and
tails continue through branches down the middle. `Retargeter` follows Unreal's IK retargeter:

- the pelvis moves as the source's does, scaled by the ratio of pelvis heights (with extra horizontal and vertical
  scales);
- each mapped chain takes its source chain's model-space rotation changes, matched along the chains by fraction of
  length, so chains of different bone counts correspond (one-to-one and off are options);
- rest poses that differ (A pose and T pose) can be aligned chain by chain first;
- IK goals, optional per chain, put limb ends where the source's are, scaled to the target's limbs;
- `retargetRootMotion` scales a root motion delta by the height ratio.

A motion-matched character retargeted from a motion set searches for its own speed and keeps the motion set's root
motion, as the Game Animation Sample does for its mannequin shown at 0.8 in w1: a smaller character runs the same clips
at the same cadence on shorter legs, its shown root keeps up with its capsule, and foot placement holds its planted
feet against the shorter stride.

Unmapped target chains keep their rest pose; spring chains or game code can drive them.

## Foot placement and IK

`LimbIk` solves two-segment limbs analytically and longer ones (digitigrade legs, insects) by FABRIK from the
animated pose, with a bend hint for straight limbs and soft reach that only eases extension beyond the animation's
own. `FootPlacement` keeps each foot's animated height above the ground beneath it, read from the environment's CPU
truth through `moonshine.world.Ground` (the snow surface included, never the GPU), locks feet the animation plants
until it carries them past an unplant radius, replants once they are back near it (a foot plants when the playing
clip holds its ball still: `AnimationClip.boneSpeed`, the ball's own speed in the clip's root-motion world, as the
Game Animation Sample's FootSpeed curves give it, blended through the blend stack as Unreal blends curves, so
blending, warping and retargeting never unplant it; a source that cannot say is measured from the pose shown),
moves the pelvis on a spring so the feet reach, and turns planted feet to the slope. A leg with a ball locks the
ball and lets the foot roll about it as animated (Unreal's pivot-around-ball lock), and every foot keeps its
animated turn through the leg's bend, as Unreal's leg IK gives its foot bone the IK foot's turn, so a knee bending to
reach never tips the foot. The default settings are the sample's while moving (plant below 60 cm/s within 10 cm of the ground,
unplant at 20 cm, a released foot springing back with stiffness 100, all on its 81.6 cm leg);
`FootPlacementSettings.STOPS` are its stop settings, which its chooser switches to while a database tagged Stops
plays, as its anim blueprint does. Each foot's ground height and slope spring towards those beneath
it (critically damped, half-lives 0.044 s and 0.065 s, the sample's floor interpolation), so a foot crossing footprints,
trodden snow and stones moves smoothly instead of jumping to every bump. A plant is reported before the ground is
read, so a footprint stamped there is the hollow the foot settles into. Thresholds are in leg lengths, so a crow and a
wyvern share settings.

`StrideWarping` runs before foot placement, as Unreal's animation warping does: when the character covers ground
faster or slower than its animation (beyond what play-rate matching covers), each foot's distance ahead of or behind
its hip along the direction of travel is scaled by the speed ratio (within half to one and a half, eased), the pelvis
drops where a longer stride would over-stretch a leg, and IK bends the legs to the warped feet. The sample itself
leaves it off; moonshine's `Animator.warpStrides` has it on, since retargeted creatures rarely move at their clips'
speed.

`LookAt` turns the spine, neck and head so the head looks at a target, as Unreal's look-at and the sample's aim
offsets do: the turn spreads up the chain, more towards the head, stops at 70°, lets go of targets behind (past
130°) and eases in and out over 0.15 s. The head's look is the character's forward at rest, whatever its bones' axes,
so any creature with a head works. An `Animator` looks at its `lookTarget` entity or a `lookPosition` game code sets.

## Spring chains

`SpringChain` gives tails, ears and wing tips secondary motion: every bone after the first springs towards its
animated position in world space (frequency and damping), pushed by gravity and wind, with bone lengths held and an
angle limit from the animated direction, at a fixed step so the frame rate changes nothing.

## Ragdolls

A `Ragdoll` beside the `Animator` makes the character's body a ragdoll fitted round its skin: a capsule for each main
bone, hinges at the knees and elbows. Its capsules follow the animated pose, pushing what they meet; once `limp`,
physics moves them and the skeleton follows, and back from limp the pose blends into the animation. It takes its pose
after foot placement, look-at and spring chains, before bone sockets, so what hangs on a bone follows the body as it
falls. See [Physics](physics.md#ragdolls).

## Game code

`Animator` (a behaviour) animates an entity's skeleton: a base pose from its `PoseSource` (locomotion, or a looping
idle clip), clips played over it with inertial blends in and out, then foot placement and spring chains. Its idle,
and a playback told to `loop`, go round whether or not the clip is marked looping, as Unreal's players loop what
they are told to (an imported clip never is; its looping flag is what motion matching reads). Before it starts, as in
the editor outside play, the character stands in its idle where the idle starts (`idleStart`), as Unreal's editor
shows a placed mesh in its animation; the clip is read away from the thread that draws (`AnimationLibrary.clipOrNull`).
`play(clip)` returns a `Playback` whose `completion` game tasks await on the game clock, so
`play(Anim.Cast).await()` reads as the specification shows; clip events and foot plants reach callbacks.
A playback that `movesEntity` moves its entity by the clip's root motion, as Unreal's montages with root motion do
(a vault, an attack, a cast), while a `CharacterLocomotion` on it waits and then carries on from where it ended.
`Playback.warp(window, target)` bends that motion within the clip's ranges of that name so the entity ends each at
the target's place and turn, as Unreal's motion warping does; the bend spreads over what is left of the window, so a
target that moves meanwhile is still met.

`BlendSpace` places clips at points of one or two parameters and blends them by where the parameters fall, as
Unreal's blend spaces do: between the samples either side along one, within the triangle round the point across two
(a Delaunay triangulation of the samples, the nearest edge outside them), the clips in step by normalised time. A
`BlendSpaceSource` makes one an animator's base pose; `Animator.addLayer` adds one as an additive layer (its poses
less a base pose, weighted, on chosen bones), for aim offsets and leans.

`Animator.debug()` says what an animator is doing this frame, for the editor's animation panel and overlays: what
drives its base pose and the clip and time showing, the playback over it, for motion matching the database, the last
choice's cost, the blend stack's clips and weights and the predicted trajectory in the world, which feet are planted,
and the stride, orientation and look warps.

`BoneSocket` keeps an entity on a bone of the animator above it, as Unreal's sockets do: the animator places its
sockets once it has posed, so a GroundContact on a foot's socket tramples snow and presses grass where the foot
falls, and a hat on the head's stays on.

`CharacterLocomotion` moves the entity from a move intent at the world's fixed step, so a server runs it with no
animation, and drives the animator by motion matching a `MotionSet`, retargeted onto the animator's skeleton. Frames
come faster than steps (a 144 Hz screen over a 60 Hz step), and the animator poses the character and plants its feet
every frame, so each frame the entity is shown between its last two steps, a step behind, as physics shows its bodies
(`CharacterPlacement`, a world system running before behaviours update). Moved only at steps, its root stood still for
frames and then jumped, and its planted feet shook. It stands on the solid ground (`Ground.solidHeightAt`, the bare
ground beneath the snow on a `SnowSurface`): snow never moves its body, its hitbox or its trajectory, and only its feet
sink into the snow through foot placement. Riding the snow its own steps trample and heap, its height shook with every
step and pressed uneven imprints back into the snow.
Both register with stable ids (`Animator.register(types)`), and an `AnimationLibrary` service resolves asset
handles.

### Player characters

`PlayerControl` lets the player drive a character, as a third-person game's player character and controller do,
through the actions of `CharacterActions` read through its `controls` (see input actions in
[game-code.md](game-code.md)). By default (`CharacterActions.moving`) W A S D or the arrow keys and a gamepad's left
stick move it relative to the facing of its `view` (a camera; the world's axes without one), Space or the pad's south
button jump, Shift or the pad's left shoulder held sprints, Ctrl or the pad's right shoulder toggles walking, as the
sample's input mapping has them, and a stick pushed less than half way walks. A game rebinds them in that map, gives
`controls` a map of its own, or enables one above it. Each step it sets the locomotion's speed for its gait (walk, run, sprint) and, unless told not
to, its acceleration, braking and turning as the Game Animation Sample's character blueprint does (firm braking once
the stick is let go, the capsule turning at once). When the motion set holds the sample's databases (as `gasp --into`
puts them in a project) and the locomotion has no chooser of its own, it chooses among them as the sample does.
`ThirdPersonCamera`, on the camera's entity, follows its target from behind and above as Unreal's spring arm does:
turned by the mouse, the pointer captured (`Input.capturePointer`, which the runtime and the editor's game view honour
while they have the keyboard), or only while the right button is held without `mouseLook`, and by the right stick;
right turns it right and up looks up, as in Unreal; nearer or farther with the wheel, catching up over a short lag and
kept above the ground. Input is read on the machine the game runs on; an online
game sends its player's moves as intents instead.

`GameAnimationSampleChooser` is the sample's dense database chooser (`CHT_PoseSearchDatabases_Dense`) as plain
Kotlin, row for row, with the inputs its anim blueprint works out (moving, starting, pivoting, turning in place,
spinning round, just landed, time to land) and the interrupt it raises on a change of movement mode or state. Games
use it as their chooser, or start from it.

## Characters on screen

A character asset is a glTF or FBX file: its skeleton, skins and every skinned mesh it places, each primitive with its
material's constant colours (`AnimatedCharacter.meshes`). A `SkinnedMeshRenderer` draws one at its entity: the
character it names, or the one the entity's `Animator` plays, posed as the animator poses it (in its rest pose until
the animator starts), slot by slot in a material asset from its `materials`, or else the model's default material for
the slot (its meta's `import material` lines, through the world's `ModelImports`), or else its glTF colours, which the
world's `MeshMaterials` resolves as for a `MeshRenderer`; `castShadows` and `stencil` as for static
meshes, and `movingShadows` (on by default): off, its shadow falls as its pose stands, drawn with the standard shadow
program even where a material moves its vertices, which costs less. A renderer on an entity without an animator of its
own follows the nearest animator above it, as Unreal's leader pose does for a modular character: a hat, a dress or
boots on child entities, each skinned to its own copy of the body's skeleton, take the body's pose by bone name
(`PoseCopy`), their own extra bones keeping their rest pose. `CharacterHost` (in `moonshine-animation-render`) draws a
world's skinned mesh renderers the same way in the editor, in play and in an exported game; the runtime and the
editor's views attach one beside the environment's host. A character's file is read on the animation library's
loading threads (`AnimationLibrary.characterOrNull`, `loading`), and its meshes read and cooked on the engine's cooking
threads (`CharacterMeshes`), never the thread that draws or animates: the views go on without the character, the
host's `loading` saying so, and it draws from the first update after its file and meshes are in, only their upload
happening then. A thumbnail or a headless game's first frame waits while `loading` holds, as it does for the world's
models. An `Animator` naming a character waits for its skeleton the same way, and is posed from the first frame after.
Its idle and the clips game code plays by asset are read on those threads too (`AnimationLibrary.clipOrNull`): a
`Playback` asked for before the character or its clip is in waits, not yet `hasStarted`, and starts on the animator's
own skeleton the frame both are; a layer added meanwhile is checked against the skeleton then. A `CharacterLocomotion`
starts matching once its motion set is built, read and built on those threads as well
(`AnimationLibrary.motionSetOrNull`: the set's file, then its skeleton's character, then its clips and databases),
`loading` holding meanwhile, so a game's time, and the editor's play, wait for it rather than any frame doing. A spring chain, made on the skeleton itself, waits for the read under
way. `AnimationLibrary.character` waits for a read under way too, rather than reading the file again. Tools that cannot go on without a character ask `AnimationLibrary.character`, which reads it at
once.

## Frame budget

`AnimationBudgetTest` animates a crowd of 32 full-detail characters on the game thread: each motion matches against
a database the size of the sample's stand-and-run set (18 040 poses on a 90-bone skeleton), retargets onto a
character of other proportions, places its feet, springs a tail and writes its joint matrices. Each stage is held to
its share of a 60 fps frame on PC. Measured on 2026-10-22 on the development machine (one thread):

| Stage, 32 characters | Budget | Measured |
|-|-|-|
| Motion matching (search, sampling, blend stack) | 2.0 ms | 0.25 ms |
| Retargeting | 1.0 ms | 0.18 ms |
| Stride warping | 0.25 ms | 0.03 ms |
| Foot placement | 0.5 ms | 0.02 ms |
| Spring chains | 0.25 ms | 0.02 ms |
| Joint matrices | 0.25 ms | 0.05 ms |
| Total | 4.25 ms | 0.54 ms |

About 17 µs per character, before animation LOD thins out distant ones. Inertial blending measured 0.36 ms for
the matching stage: its per-bone springs cost more than sampling the two or three clips a blend stack holds.

`SkinnedBudgetTest` draws the same crowd on the GPU, 32 characters of 20 000 triangles skinned to 90 bones, all in
view and at full detail (the worst case, before culling and levels of detail), at 1920 × 1080 through the renderer's
four shadow cascades, prepass and shading. Discrete GPUs are held to the budget;
integrated GPUs get four times as long. Measured on 2026-10-22:

| Pass, 32 characters | Budget | RTX 4080 | Radeon integrated |
|-|-|-|-|
| Skin cache | 0.5 ms | 0.03 ms | 1.67 ms |
| Shadows (64 draws over 4 cascades) | 1.0 ms | 0.09 ms | 2.95 ms |
| Prepass | 0.5 ms | 0.03 ms | 1.33 ms |
| Shading | 1.0 ms | 0.04 ms | 1.91 ms |

These figures were measured when the skin cache wrote the renderer's whole 48-byte vertex: on the integrated GPU that
cost twice what a 16-byte position-and-normal cache did (0.88 ms), all of it in memory traffic. Since 2026-10-23 it
writes the 20-byte deformed geometry stream (the tangent frame mesh materials with normal maps need, colours and
texture coordinates read from the mesh), less than half the bytes; it has not been measured again yet. At the
flagship's scale, 100 creatures of 64
kinds and 8.2 million vertices skin in 2.2 ms at full detail on the RTX 4080 (0.8 ms when they share one mesh), VRAM
bandwidth. When video memory is full (the flagship's main level peaks at 15.7 of the RTX 4080's 16.4 GB), buffers
allocated last are placed in system memory, and the passes reading them take ten to thirty times as long: the
creatures did, until their cache was reserved before the level loaded.

## Command line

```
./gradlew :moonshine-animation-tools:run --args="inspect character.glb"
./gradlew :moonshine-animation-tools:run --args="import character.glb --out assets --root root --loop _Loop"
./gradlew :moonshine-animation-tools:run --args="database --skeleton assets/character.skeleton --clips assets --out dbs --set idles=Idle --set runs=Run --mirror Turn"
./gradlew :moonshine-animation-tools:run --args="retarget mannequin.glb witch.glb"
./gradlew :moonshine-animation-tools:run --args="sample --out walker"
./gradlew :moonshine-animation-tools:run --args="convert character.fbx --out character.glb"
```

What reads Unreal's own data, the Game Animation Sample's T3D and an Unreal project through the bridge, is the optional
Unreal module's (`moonshine-unreal`), whose command line runs it, and so does `moonshine` with the module present:

```
./gradlew :moonshine-unreal:run --args="gasp --t3d t3d --clips glb --roots roots --out gasp"
./gradlew :moonshine-unreal:run --args="unreal-motion --project game.uproject --mesh /Game/Characters/Hero --out exported"
./gradlew :moonshine-unreal:run --args="gasp --t3d t3d --clips glb --out gasp --into ../my-game --mesh SKM_UEFN_Mannequin.glb"
```

Every command that reads a character or clip takes `.fbx` as well as `.glb` and `.gltf`. The opt-in
`ReferenceAssetsTest` (`-Pmoonshine.animation.assets=<directory>`) imports every exported reference character and clip,
glTF or FBX, checks bind poses are exact, and retargets clips onto every character. With
`-Pmoonshine.animation.motion` (the sample's rebuilt `motion` directory) and `-Pmoonshine.animation.characters` (a directory
of character models), it retargets the sample's run onto every character there, each rig found on its own and every
pose finite: on the flagship project's export, its 102 creature skeletons (bipeds, quadrupeds, birds, fish, dragons
and automata).
