# The editor

dittocode's editor ships with the engine and runs on it: its environment view draws through the engine's renderer, so it
shows exactly what the game renders. This document records how `dittocode-editor` meets the
[specification](dittocode-specification.md#tooling) and why it is built the way it is.

## Running it

```
./gradlew :dittocode-editor:run                    the project browser
./gradlew :dittocode-editor:run --args=<project>   straight into a project
./gradlew :dittocode-editor:packageApp             build/package/dittocode/dittocode.exe
```

The packaged editor carries its own Java runtime and never depends on the working directory, so it starts the same
from a shortcut, a file manager or a terminal. Its folder holds the launcher and two folders: `runtime/`, its Java
runtime, and `app/`, everything else (the jars, the example projects, the shader compiler and the runtime image games
export from). The engine's shader modules, some of which port third-party materials licensed to ship only inside an
application, are in a jar of their own, not files of the install: as slangc first compiles, the editor writes them
into a folder of its own in the system's temporary folder, deletes it as it ends, and deletes any an editor left as it
crashed. It ships only what runs on the platform it was packaged on: no other platform's native libraries, and
on Windows none of the C runtime files Java carries for Windows 7 and 8, which Windows 10 and later never load. With no arguments it opens the project browser: recent projects to
reopen with one click, a new project from a name and a location, or any project through the system's file picker.
Nothing asks for a typed path. A new project is made as `dittocode new` makes one: a first environment with a camera, a sun
and a sky, and game code whose example behaviour spins a cube in it, so playing shows the code at work. The browser
also offers the examples that ship with the editor, the feature tour among them, and opens a copy of the person's own
in their projects folder, so the shipped one stays as it came.

Picking a project is answered at once: the start window says it is opening it and what it is doing, indexing its
assets (so many of so many, with a bar) and then opening its environment, while the work runs off the interface's
thread. A project that will not open says why there, and the browser stays as it was.

## UI technology

The editor's UI is [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) for desktop, as the
roadmap asks of dittocode's UI: real Compose, styled with dittocode's own theme, icons and controls rather than
Material's. Engine views (the environment view, the game view) are Vulkan swapchains presenting straight into AWT canvases
embedded in the Compose layout (`VulkanCanvas` in `dittocode-gpu`), so they cost no copies and draw at the GPU's own
pace. One device presents to every view; a view moved into its own window, or back, gets a new swapchain on its new
native window. Popups and menus are windows of their own, so they show above the views they overlap; Compose draws
through OpenGL, as Skia crashed through Direct3D making popup windows on Windows. The editor's window opens as it was
left, maximised or where and as large as it was, unless the screen it was on is gone. Every window's
title bar takes the colour of what lies under it (on Windows 11 exactly, on Windows 10 dark), so frames read as part
of the editor rather than pale strips above it. Dialogs confirm with Enter and cancel with Escape.

Everything runs on the UI thread, which owns the open environment: views never read an environment mid-edit, and edits never wait
for a render thread. Views draw only when something changed. A frame over a second in coming is a freeze someone sees:
the console then says how long the interface was held and in what code (InterfaceWatch), so one that happens now and
then says where. While the game plays, the inspector shows its values anew ten times a second.

## Modules

The editor's tools that make whole kinds of work their own (the IDE module for shaders and game code, the plant
module, and those like them) are Gradle modules of their own, developed apart from the editor and from each other
(her note, 2026-10-26). Each depends on the editor only through a narrow extension API (the document types, panels,
commands, asset kinds and inspectors it adds), and the editor never depends on any of them, so one can be built,
tested and shipped without the others, and taken out as an app of its own. The IDE module is `dittocode-ide` (the
shader editor: `ShaderEditing`, `SlangIndex`, `SlangSyntax` and the shader panel; the code editor in `dittocode.ide.code`; the TextMate engine in `dittocode.ide.textmate`), which the Kotlin
support joins; the plant module's editor is `dittocode-plant-editor`, and input maps' `dittocode-input-editor`. What stays in the editor is what the engine's
own tools need of a shader: compiling it and drawing it live (`ProjectShaders`), the shader preview beside it, which
draws a material wearing it, and opening a file in an outside code editor (`CodeEditor`).

The API is `dittocode.editor.extension`. An extension implements `EditorExtension` (an `id`, and `install(host)`) and
lists its class in `META-INF/services/dittocode.editor.extension.EditorExtension`; the editor finds every one on its
class path as it starts (`java.util.ServiceLoader`) and installs each once, before any project opens. Through the host
it brings:

- component types, registered into every world the editor makes (`editorComponentTypes()`), the playing game's too, so
  their typed properties show in the inspector as any component's do, and their icons (`componentIcon`), which their
  inspector headers and the list of components to add show, and the hierarchy and quick search for an entity they are on;
- how an asset kind looks and behaves (`AssetKindSupport`): its icon and colour, what the asset browser's Create menu
  makes of it, the document it opens as, what its thumbnail draws (a `ThumbnailSource` placing what shows of the asset
  in a lit world, framed as a model is), and the types its assets load as (`types`), so a property such as
  `asset<PlantGenerator>()` is picked from that kind's assets and shows its icon while empty; and how its assets stand
  in the environment (`place`, an `AssetPlacement` filling a new entity named after the file), so they are dropped in a
  view or on the hierarchy and placed by clicking, as models are, each one named undo step. The kind itself comes from the module through
  `dittocode.project.AssetKindProvider`, so the asset database, export and validation know it as a real kind;
- documents (`DocumentType` → `EditorDocument`): its tab, its title, tip and icon, whether it is unsaved, its own named
  undo (or none, where what it shows undoes as it is typed), which Ctrl+Z, Ctrl+Y and Ctrl+S reach while it is in
  front, and what it shows in the middle; the save prompt asks about it as its tab closes and as the editor or the
  project closes. While one is in front, the editor's shortcuts that act on the environment do nothing. A kind the
  editor knows itself opens as an extension's document through `documents(kind, type)`, as shaders open in the IDE
  module's; a document of a file that is none of the project's assets, as an engine shader module gone to, has no `asset`. A
  document of text is a `TextDocument`, whose file and text the editor's own tools read, as the shader preview draws
  what is typed. A document works through its `DocumentContext`, one for each open project: the project's assets
  as the editor holds them edited (`AssetEditing`: an edit held unsaved is among the environment's unsaved work, saved
  with it, dropped with it and kept from a crash, and saving one alone asks whose to keep where its file changed on
  disk), the pinned Slang compiler, the views' live drawing of an asset (`drawLive`, what a shader was last found to
  compile as), opening, showing and closing documents, an engine view of the document's own (`preview()`, an
  `EnginePreview`: a world the document fills with `show`, drawn by the engine as the material preview draws, lit as the
  open environment or as a product shot, turned by dragging and zoomed by the wheel, its world and materials reading
  the document's unsaved bytes for its own asset where it gives them), and what an extension shares among its documents
  for as long as the project is open (`shared`);
- items for the asset browser's right-click menu, said for where it opened (`AssetMenuPlace`: the asset or folder, and
  the project's `DocumentContext`, for the console and opening what an item made);
- commands quick search finds and runs.

The editor ships and runs with its tool modules: `dittocode-editor`'s `bundledModules` names them (today
`dittocode-ide`, `dittocode-plant-editor` and `dittocode-input-editor`), and they join its class path as it runs (`./gradlew :dittocode-editor:run`) and as it is
packaged (`packageApp`), never as it compiles or tests, so the editor's own tests run without any of them and each
module's tests with it alone.

Component types a module brings to games as well as to the editor, as the plant module's `Plant`, come through
`dittocode.scene.ComponentModule` on the class path (`META-INF/services`), which the engine's component types
(`EngineComponents`) take in, so the command line's tools and exported games know them too.

## Layout

The main window opens on a tall tab bar, which on Windows is its title bar too: the logo and the window's title, the
menus behind the hamburger (File, Edit, Entity, View and Help), then the open documents as tabs, as a code editor's
are: the environment, the game, each other player's game while it plays online, and each open shader file, whatever
its type, which closes from its tab, an unsaved one wearing a dot there until the pointer is on it. At its end come the
game code's state, play, pause and step, the players, Export, quick search, undo and redo, named after the step they
take, and on Windows the window's own buttons. A press on its empty part moves the window, which snaps to the screen's
edges and halves as the system's own title bar would, a double-click maximises it, and its top edge resizes it; other
systems keep their own title bar above the tab bar. The window's title marks an environment with unsaved changes with
an asterisk ("Main* — Feature tour — dittocode").

The document in front fills the middle, its toolbar under its tab, darker and joined to it: the environment's says
what the view shows, how it sees and draws, the grid and its stats, the environment's live time, brushes and season
preview, then the transform tools; whether gizmos follow the world's axes or the entity's own, named World or Local;
and snapping, for moves, turns and scaling each on its own as Unreal's toolbar has it, each one control of a magnet,
filled with the accent while that kind always snaps, and its step, at full strength only then. Round the middle are
three panes, left, right and bottom, each holding tabbed panels and splitting in two, the left and right panes one
over the other and the bottom pane side by side. By default the right pane holds the hierarchy over the inspector and
the bottom pane the assets, console, profiler and history; the left pane is empty, so it takes no room, and opens for
whatever is docked in it. Some panels belong to a kind of document and show only while one is in front: the hierarchy
and the inspector beside the environment, the shader preview beside a shader, in the left pane; bringing one forward
from the View menu brings its document with it. The other panels show beside every
document. Splitters resize the panes and their halves.

The status bar's left end says what the pointer and keys do in the environment view now, as Blender's does, where it
has room at any size: on a gizmo handle what dragging it does and how Ctrl changes it, while flying the keys and the
speed, with a tool or a selected gradient what its gestures do. After it come the latest message, notes fading after a
few seconds while warnings and errors stay, then the selection, the entity count and the frame rate.

Any panel moves to another pane or into a window of its own from its tab: dragged, the tab shows where it would land,
lit over the panes: another pane, a place among its tabs, a pane's far part (its lower part, or the bottom pane's
right), which splits it, or the edge where an empty pane would open; let go outside the window, the panel floats in a
window of its own there. Its window button, showing as the pointer rests on the tab, and its right-click menu do the
same, and closing that window docks it back. The environment and the game float from their tabs in the tab bar too.
The layout is saved per user and reopens exactly as it was left; View ▸ Reset layout restores the default.

| Panel | What it does |
|-|-|
| Environment | The environment through the editor camera, with the grid, entity icons, the selection and the active tool's gizmo. |
| Game | The game's camera at the project's resolution and aspect ratio. |
| Hierarchy | The entity tree: select, rename (F2 from anywhere, or double-click), drag to reparent or reorder; a model or environment dragged from the asset browser onto an entity goes under it, where it stands, or below the rows, at the top level where the view looks, whatever would take a dragged asset lighting as it passes; search: by name, each match saying where it sits and the letters it matched standing out, or by a component's kind with `t:`, as `t:camera` finds every camera. Up and Down move through it, Shift selecting on, and Left and Right close and open entities, stepping out to a parent and into children, as file trees do. Pointing at a row offers hiding the entity, with everything beneath it, from the environment view, and locking it so clicks there pass through it; both are the editor's own and are forgotten when another environment opens. H hides the selection, Shift+H everything else, to work on it alone, and Alt+H shows everything again. Ctrl+G groups the selection under a new entity in the middle of it, each keeping where it stands, as one undo step. |
| Inspector | The active entity's name, transform and components, each component under its kind's icon, every property with the editor its type calls for: numbers in their units, and those with a short range filling like sliders over a rail, their range in their tooltip; a component's properties can stand under headings its code gives them (`.inGroup("Rates")`), and those it does not use now, as a radial brush's radius on an outline brush, show dimmed, saying when they are used, and can still be set (`.onlyWhen`). The transform's menu puts its position, rotation or scale back to rest, and copies it to paste onto other entities, whole or in part; the entity's own menu copies its stable id. A reference to an asset or an entity shows what it points at by its icon and name, goes to it (in the asset browser, or selected in the environment), clears it, and opens a picker on its ▾: the project's assets of its kind, or the environment's entities, found by name or by where they sit. Empty, it says so in its label's word ("No model"), which its picker searches
and clears in too, with the dimmed icon of what it takes; where its component then draws another's, it says whose:
a skinned mesh renderer with no model of its own reads "From Animator: Walker.gltf". Vectors show their unit after
their label, as the transform's rows do (`vec3(…, unit = "m")`), and rotations degrees. A property can take its name
and unit from what it holds (`.namedBy`), as a painted gradient's value reads "Snow depth" in metres, and one the game
sets rather than a designer (`.setBy("gameplay")`) shows as it stands, unedited. Dragging the edge between the names and
the values moves every row's at once, kept across projects; a name cut short ends in an ellipsis and is said whole on
hover. The padlock beside the name holds the inspector to the entity or asset it shows, whatever is picked next, to drag assets into it or compare; it lets go once that is gone. |
| Shader preview | Beside an open shader: a material drawing with it on a shape or a model, as the [shader editor](#shader-editor) says. |
| Assets | The project's assets: a tree of their folders beside the folder shown, with breadcrumbs, thumbnails, type icons, names with their extensions dimmed, as their icons say them too, hover previews, search and file operations; an asset's path in the inspector reads as the browser names it, "Assets › characters › Walker.gltf", each folder opening here when clicked; dragging an asset onto a folder, in the tree or among the tiles, moves it there, and an environment open in the editor follows its file. Create makes a folder, an environment or a post-process profile, or imports files, as dropping them from the file manager does. The folder is watched, so the view keeps up with changes made elsewhere; its menu hides the tree, shows the folder in the file manager or rescans it. Images show themselves; models and environments show as the engine draws them, with the project's materials (a model's own defaults included), an environment through its camera as its game would, or framed whole when it has none, as a prefab; each is drawn between frames and cached until it changes. Ctrl and the wheel make the thumbnails larger or smaller. The arrow keys pick the tile beside, above or below, Enter opens it, F2 renames it, Delete deletes it, and Backspace goes up a folder. |
| Console | The editor's and the game's messages, filtered by level and text; Collapse shows each message once, where it last came, with how many times. Clicking a message shows it whole beneath, with a failure's stack. The status bar shows the latest, and clicking it brings the console forward. A message that points into the game code, a compiler's error or the first frame of a failure in the game's own sources, opens there on a double-click, in the code editor Preferences choose: by default IntelliJ IDEA, or else Visual Studio Code, whichever is found first. |
| Profiler | Each frame's time: the frame rate and its history in milliseconds against the 60 fps budget, drawn across; the game's update and the environment view's recording; then each system's parts of the frame, the renderer's passes and the environment's stages, under the system's name with its GPU and processor time, each part against its own budget, as `dittocode budget` holds them (the renderer's passes `RenderBudget`'s for the GPU, discrete or integrated, the environment's stages `EnvironmentBudget`'s at its quality), filling to it and red past it, its budget beside it and how far over in its tooltip. A stage the environment draws inside the renderer's passes is shown dimmed and counted once in the GPU's total. The view's size the passes were measured at is said beside the budgets' own, 1920 × 1080. |
| History | The environment's undo history: every named step since it opened, each saying what it changed and on which entity ("Set base color of Lantern"), the current one marked, undone ones faded and slanted below it, and Saved where it was last saved. Clicking a step undoes or redoes everything up to it. |

Quick search (Ctrl+Space, or Ctrl+K, or the search box in the tab bar) opens in the middle of the window, a way down it,
and finds, as you type, every menu command and
tool, the open environment's entities and the project's assets, ranking whole words and their starts first, the letters it
matched standing out; it grows with what it finds. Up and Down choose; Enter runs a command, selects and frames an
entity, or shows an asset in the asset browser, opening it when it is an environment, as its foot says.

## Environment view

While an environment comes in, as a project opens or another environment does, the environment and game views each
show a card at their foot once loading has lasted a moment: how many of its models are read, cooked and on the GPU and
how many of its materials are made, with a bar for how far they have come together, how many characters' meshes are
still being read and textures still streaming, and for how long it has been loading. What has arrived draws already,
so the view is never blank; the view draws every frame while anything is on its way, textures streaming their detail
as it moves among them, so each part shows as it arrives, and the card goes once everything is in. A quick load, or
textures streaming alone, shows no card at all.

| Input | Does |
|-|-|
| Click | Picks; Ctrl toggles, Shift adds. Clicking the same spot again picks the entity behind. |
| Drag from empty space | Selects everything in the box; Shift adds, Ctrl toggles. |
| Q, W, E, R | Select, move, rotate, scale tools. X toggles world and local axes. |
| Ctrl while dragging | Snaps: moves to the grid (world space) or whole steps (local), turns in angle steps, scales in steps. |
| Shift while dragging the centre | Sticks the selection to the surface under the pointer, the ground or another entity: the bottom of what the active entity draws rests on it. |
| Escape while dragging | Cancels the drag, leaving nothing to redo. |
| F | Frames the selection with a short glide, or everything when nothing is selected. |
| Ctrl+1 … 9, 1 … 9 | Keeps the view as one of the environment's nine bookmarks, in the project's cache, and glides back to it. |
| End | Drops the selection to the ground: each entity comes to rest with the bottom of what it draws on the highest surface under its middle, the terrain or another entity, as one undo step. |
| Alt + left drag | Orbits the selection's middle, the view turning with it so it stays where it shows; with nothing selected, the pivot. |
| Middle drag | Pans: the point under the pointer follows it. |
| Right drag + W A S D, Q E | Looks and flies; Shift flies faster. The wheel, while flying, sets how fast, and the view's header shows it. |
| Wheel | Zooms towards the pivot. |
| Orientation gizmo | The world's axes in the view's top-right corner, as the view sees them. Clicking an end glides round the pivot to look from it: from the right (+X), above (+Y) or the front (+Z), or the other side; clicking the end the view already looks from turns it round. The header says what a click will do. |

Each environment opens where the view was left in it, kept in the project's cache (`.dittocode/viewpoints`); an
environment the view never looked at opens from where its game's camera stands, looking as it looks. Opening an
environment, as a prefab is
opened from its instance, remembers the one left: the view's header and the File menu offer Back to it by name
(Alt+Left), as a browser does. File ▸ Open recent lists the project's environments opened or saved most lately, kept in its
cache.

The view draws the world as the game does, through `WorldRenderer` and `CharacterHost`: meshes, animated
characters (at rest outside play), the sun, the sky light and the environment. Clicking picks meshes, and characters
as they stand, by their triangles, so a click through a hole or between a character's legs reaches what lies behind;
a character is bounded by its joint boxes posed, so nothing waits on its model file, and its triangles are read on
the background the first time a click reaches it or it is selected (until then the click hits its joint boxes);
a selected mesh or character is outlined, whatever stands in front of it, and F frames it. Gizmos keep a constant size on screen and are hit-tested against the
same geometry they draw; Alt-dragging the gizmo drags out a copy of the selection, as in Unreal, the copy and its
move one undo step. A right-click that does not look about opens a menu for what is under the pointer, selecting it:
what the hierarchy's menu offers for an entity, and creating anything where the click landed on the ground. Copies, duplicated (Ctrl+D) or pasted beside what has the name, are named apart from it, counting
on from the highest number of the name: a copy of "Rock" beside "Rock 2" is "Rock 3". Entities without geometry show as icons and are picked by them. Environments and models dragged in
from the asset browser land on the terrain under the pointer; a model becomes an entity drawing it, and an environment a
[linked instance](#prefab-instances) of it.

The environment and game views draw the project's [materials](projects.md#materials-shaders-and-textures) as the game
does, each view making its own from the material assets and making them again when a material, shader or texture
changes, by the editor or outside it. Shaders compile once and are kept among the project's cooks; a material that
cannot be made draws as the standard material, and the console says why, once.

File ▸ New environment (Ctrl+N) starts an environment with a camera looking at its middle, a sun and a sky, so it is
seen and lit from the start; an environment made in the asset browser, as prefabs are, starts empty. File ▸ Open
environment (Ctrl+O) picks one of the project's environments through the system's file picker, as double-clicking it in the asset browser does.

The Entity menu creates empties, a cube, a sphere or a plane (meshes built into the engine, which need no asset), a
sun and a sky light, a camera that sees what the view sees, the environment's parts (its settings, a terrain, radial
outline and painted [painted gradients](#painted-gradients), weather and foliage) and a post-process volume. Align with view (Ctrl+Shift+F) moves the
selection to where the view stands, facing as it looks, as one undo step, so a camera then sees what the view sees;
Align view with selection looks from the active entity as a game camera there would. The hierarchy's menu selects
every instance of an entity's prefab, or every entity drawing the same model.

Components without geometry show what they do: a camera its view as a frustum at the game's aspect ratio, a sun its
light as rays, a post-process volume its box or sphere, a painted gradient its reach on the ground; selected ones in
the selection colour; a camera the view looks from draws none. The Show menu in the view's header turns each kind on
or off, entity icons among them, and the environment's post-process volumes, to see its own lighting and colours (the game
view always has them), and whether the view draws every frame or only after a change. Its Environment fields draw one
of the environment's fields on the ground in place of its material, whatever the ground's look: the wind, its
direction as hue and its speed as strength, streaked along it; trampling, of grass and of snow; standing water and its
ripples; or lying and packed snow. While one shows, the header says which, with the way back, and the view draws every
frame, as the fields move by themselves. The menus beside it choose how the
view sees, with perspective or straight from the top (+X to the right, -Z up, whichever way the view faced), bottom,
front, back, left or right without it, as Unreal's
viewport menu does (orbiting or flying sees with perspective again; panning and zooming keep the side; the grid lies
across a front or side view; a move gizmo's plane handle seen edge-on is put away, fading in as the view turns to it),
and, from a side, a Section: the view then sees only a slice through the environment, from a reach Before what it
looks at (towards you) to a reach Beyond it, two metres each way at first, so what stands in front of what is being
edited, or behind it, stays out of the way, as a plan is drawn cut through one floor. Clicks pass through what it cuts
away, framing a selection (F) moves the slice to it, and the view keeps its section, with its side, when it closes and
in its bookmarks; with perspective it cuts nothing until the view turns to a side again. Then
how it draws the environment, to see one part of its look alone, as Unreal's view modes
do: lit as the game is, unlit (its base colours), lighting only, its normals, or its edges as wireframe (Alt+4, 3, 6,
5 and 2). Beside it, the grid's button
and Stats, which shows the [view's stats](#view-stats) in its corner. At the header's
other end, how fast the camera flies, which the wheel also sets while flying; help with getting about, which opens
every shortcut; and framing the selection.

## Environment brushes

The environment view's header carries the environment's controls. The clock runs the environment's time while editing, so
wind blows through the grass, trampled snow refills, wet ground dries and spells fade; no behaviour runs. The spells
(frost, thaw, rain, gust, bloom) cast where the button goes down and again along a drag, each fading as it would in
the game; the test body walks through the ground along a drag, trampling snow, printing soft ground and pressing grass
exactly as a game's bodies do. `[` and `]` resize the brush, whose ring lies on the ground. What they do is the
environment's running state, as a game's play is, so it is neither saved nor undone; resetting the ground builds the
environment's world again from its text, keeping its undo history, and clears it.

The test character tries it with a real character. A click on the ground sets it down there, facing as the view
does; W A S D walk it along the ground as the view faces, Space jumps, and the view follows it. It walks with one of
the project's motion sets (the environment's own characters', unless another is chosen beside the button), motion matched,
planting its feet on the ground and trampling snow, printing soft ground and pressing grass as the game's characters
do; a character of the environment's that walks with the same set lends it its animator, locomotion, ground contact and
skinned mesh settings, so it moves as the game's does. It lives in a world of its own that borrows the
environment the open environment builds, so nothing of it is saved or undone, and it leaves when Escape, a tool, a brush or play puts it away.

## Environment tools

The environment tools sculpt and paint the environment, as Unreal's landscape and foliage modes do, from a strip down
the left of the environment's tab: the cursor first, which goes back to selecting with the transform tools, then the
tools for what is selected, sculpt and paint with a terrain, foliage with a foliage and season with a painted gradient,
the one chosen staying while it is. Choosing one opens its pane beside the strip, as Shift+2 does with the tool used
last, a foliage or gradient selected being the one it paints; the pane shows only while one is chosen. It has a tab for
each:

| Tab | Works on | Tools |
|-|-|-|
| Sculpt | The terrain the environment draws | Raise or lower, flatten and smooth; the terrain's heightmap |
| Paint | The terrain the environment draws | Paint the layer chosen in its palette |
| Foliage | The foliage chosen in its palette | Paint and erase, with its model and rules below |
| Season | The painted gradient chosen in its palette | Paint and erase, with what it paints below |

Each finds what it works on, so nothing needs selecting first: the terrain the environment draws, its first active
one, and in Foliage and Season the one clicked in the tab's palette, else the environment's first. What a tab lacks,
it offers to add: the environment settings, a terrain, foliage or a painted gradient. Every tool shares one brush: its
radius, which `[` and `]` change, and for the tools that blend, its strength and falloff. The tool in use shows in the
environment view's header with what it works on; its close mark, the pane's own, Escape, the cursor or a transform
tool puts it away, and its pane with it. A terrain's, a foliage's and a painted gradient's inspector each have a button
into its tab. A double-click on the ground selects its terrain; a single click passes through it, as it covers
everything. A double-click on the sky, above the horizon with nothing there, selects what lights it: its sky light,
else its sun.

## Painted gradients

Painted gradients are the designers' brushes of season and weather, each lying on the ground in its channel's colour:
a radial one fades out from its middle, an outline one fills the shape its child entities trace, and a painted one
applies where it is painted with a brush, as terrain layers are. The Entity menu makes each: an outline gradient
starts as a square ten metres across, its four corners its children.

Selected, a gradient is drawn on a dark edge, so it shows on the snow it paints, and an outline's soft edge shows
dashed where its painting fades out. It shows handles: a radial one's four, round its ring, drag its radius. An outline's corners drag
along the ground; the middle of an edge, shown wherever the edge is long enough on screen, drags out a new corner
there; and Ctrl+click removes a corner, while three would be left. Ctrl snaps a drag to the grid, as it does the
gizmo's. Each drag is one undo step ("Undo add Corner 5 to Snowfield"), and Escape mid-drag takes it back, a corner it
added too. The view's hint says what pressing the handle under the pointer does; the gizmo lies over the handles, as
it is drawn. The corners stay plain entities, so the hierarchy, the inspector and the gizmo move them too.

### Painting season and weather

A painted gradient applies its channel's value (autumn, snow depth, wetness) wherever its mask is painted over its
rectangle, `width` by `length` metres, turned and scaled with its entity. Made from the Entity menu (Environment ▸
Painted gradient) or the Season tab's New painted gradient, it starts 64 metres a side, chosen in the Season tab with
its paint tool, and dragging in the environment view paints where its value applies; Shift erases, as the erase tool
does. The brush's size, strength and falloff sit in the tab, under the paint and erase tools, and what it paints below
them; `[` and `]` resize it. Painting moves the mask toward
full under the brush, by its strength a second, so holding still fills in about a second and a quick pass leaves a
wash, blending at the falloff into what is around it. The environment paints each change as it is made, in every view
and in play.

The mask is a `.gradientmask` asset in `masks/`, made at the first stroke at half a metre a texel (2048 at most across)
and named after the environment and the brush without spaces; its file is written as the environment saves. Every stroke is one undo step ("Undo paint Autumn
patch"), the stroke that made the mask taking it off again; Escape mid-stroke puts the mask back. Painting is an
unsaved edit of the mask's asset, kept safe from a crash, saved with the environment and dropped with it; a mask changed
on disk loads again unless it has unsaved painting.

## Painting foliage

Foliage scatters copies of a model over the ground: an entity with a mesh renderer, whose model each copy draws, and a
`Foliage` component, which holds the copies. Paint as foliage, in a model's inspector or its menu in the asset browser,
makes one and takes up the Foliage tab's paint tool; the Entity menu and the tab's Add foliage make one without a model,
which its model row in the tab gives it. The tab lists the environment's foliage, and with the paint tool chosen,
dragging in the environment view paints copies of the one chosen there under the brush; Shift erases them, as the erase
tool does. Its model and rules show below the brush, to change as it is painted.

Painting fills the brush towards the foliage's density, a little each frame, so holding it still fills it and a quick
pass leaves a sprinkle. Each copy stands where the ground's slope and height fall within the rules, no closer to
another than the spacing, scaled between the smallest and largest scale, turned to a heading of its own if asked, and
leaning with the ground as far as asked. `[` and `]` resize the brush. Every stroke undoes as one step ("Undo paint
Shrubs"); Escape mid-stroke puts the copies back. The copies live in a `.foliage` asset made at the first stroke, named
after the environment and the entity without spaces, and written as the environment saves, one line a copy, so painting diffs line by line; they stand relative to the entity, so moving it
moves them all. A selected foliage outlines every copy, but not while it is being painted, as in Unreal's foliage
mode, and clicking any copy picks it. Paint density fills the brush to a share of the foliage's density, and Erase
density thins it to another, the copies that go chosen at random; at nothing, erasing takes every copy under the brush.

## Placing models

Place by clicking, in a model's inspector or its menu in the asset browser, makes each click in the environment view stand
a copy of it on the ground under the pointer (the terrain, or the plane at height zero), each copy an entity drawing
the model and an undo step of its own ("Undo place Boulder"). A ring marks where the next copy will stand, with a line
showing which way the ground faces there. Each copy turns to a heading of its own, and with lean with ground it tilts
as the ground slopes instead of standing upright; both are boxes in the model's inspector. Escape, a transform tool
or a brush stops placing.

## Game view

The game view shows the environment as the game draws it: through its active camera (the active `Camera` of highest
priority), at the project's resolution, scaled to fit the view with bars round it, with nothing of the editor's drawn
over it. Its header chooses the camera it looks through, the game's own or any other of the environment's, to see what
it sees without changing anything, with Select to pick it, and the size it draws the frame at: the game's own, or a
common monitor's, or a phone held upright, the view's own choice, not the project's. An environment without a camera
offers to make one from the environment view. It draws every frame while the game plays, and after each change otherwise.
Both views share the world's environment, each with its own camera's rings, so trails and spells show in both. Stats,
at the header's end, shows the [view's stats](#view-stats) in its corner.

## View stats

The environment and game views each show their own stats in their top-left corner, on their own: from Stats in the
view's header, View ▸ Environment view stats and Game view stats, or their keys (Ctrl+Shift+H and Ctrl+Shift+G unless
the keyboard preferences say otherwise), kept across sessions. They measure that view alone, so they can be trusted where
a driver's overlay measures the editor's window: the frames it presented a second; the time between them, the
shortest and the longest; the processor's time preparing and recording a frame, leaving out waiting for the GPU; the
GPU's time for its passes, from the renderer's and the environment's own timestamps (the environment view's grid,
icons and outline come after them); the draws and triangles it recorded; its three slowest passes; and, in red, the
parts of its frame over their budgets, as the profiler holds them ("Over budget: grass shading 3.10 of 2.50 ms"). Each number is
averaged over half a second, so it reads steadily, and its text is made only then. A view that drew nothing for half a
second says it is idle: the environment view draws only after a change unless Show ▸ Draw every frame is on, and the
game view only while the game plays or just after a change. While the editor rests behind another program (see
[Preferences](#preferences)) the stats say "Background · 5 fps cap", the frame rate muted rather than held against the
budget, until the keyboard is back and numbers measured since show.

## Terrain tools

The Sculpt and Paint tabs work on the terrain the environment draws: raise or lower, flatten, smooth and paint. While
one is chosen, the environment view sculpts instead of picking: the brush lies on the ground under the pointer, its outer
ring where it reaches and its inner ring where it works at full strength, and holding the left button works the
ground under it every frame, held still or moving.

| Tool | Does | Shift |
|-|-|-|
| Raise | Lifts the ground, faster the larger the brush, so strokes shape hills to its size. | Lowers |
| Flatten | Levels the ground at the height where the stroke began, or at a set height every stroke levels to; Ctrl+click takes the ground's height there. | |
| Smooth | Smooths bumps and creases away. | |
| Paint | Paints the layer chosen in its palette, which the ground's colour and the grass follow. | Paints the base layer back |

`[` and `]` resize the brush, by its radius; strength and falloff sit beside it. The tool chosen shows in the view's
header, with what it works on, and the close mark there puts it away. Every stroke undoes as one step named for its
tool ("Undo raise terrain", "Undo paint dirt"), however long it ran, and keeps only the ground it covered. Escape
mid-stroke puts the ground back; Escape otherwise, or a transform tool, puts the terrain tool away.

Paint lists the terrain's layers, as Unreal's landscape mode lists its target layers: the base first, each in the
colour the brush ring and the environment view's Layers field show it in, and a click chooses the one the brush paints.
The terrain's material names them; a terrain without one, or with one that names none, has the environment's own:
grass, dirt, lawn, flowers and light flowers. **Edit the layers** opens the material, whose inspector names each layer
in one word with how densely grass grows on it, adds one after the last (five at most) and takes the last off.
Painted ground keeps its layers by their place in that list, so renaming one keeps what was painted with it.

The ground lives in a heightfield asset (`.heightfield`), which saves with the environment. Flat ground, which has none,
becomes `terrains/<environment>.heightfield` at its first stroke, assigned in the same undo step. Like every asset a
stroke makes, it has no file until the environment saves, and then only while something uses it: work dropped, or a
stroke taken back, leaves nothing in the project, and an asset reference shows it as not saved yet. No name the editor
makes for a file has a space: a name already taken gets a number, as `rock-2.png`, and new folders, environments and
post profiles start as `NewFolder`, `NewEnvironment` and `NewPostProfile`. Every world the editor
makes shares its heightfields, so play mode, hot reload and edits to the environment's settings, which build the
environment again, all keep what was sculpted. A heightfield changed on disk by git or an agent loads again unless it
has unsaved sculpting; then it asks whose to keep, as the environment does (see [changed on disk](#changed-on-disk)).

Below the tools, the terrain's heightmap imports from and exports to a greyscale PNG, as World Machine, Gaea, Unreal
and Unity exchange heights: its black and white stand for the heights set there, the terrain's own lowest and highest
until changed, in metres above the terrain's entity. Export writes 16 bits a grey, one pixel a texel, x along the
terrain's x and rows down along its z, and says how many texels lay outside black and white and were clamped. Import
reads 8- or 16-bit greys, or a colour image by its red, resampled to the terrain's texels, as one undo step ("Undo import
heightmap"); flat ground gets a heightfield of its size and texel, written as the environment saves.

## Undo

Every change is a named edit on the environment's undo stack ("Undo set albedo", "Undo move Witch"): properties,
transforms, names, activity, components added or removed, entities created, duplicated, pasted, reparented or
deleted. A gesture (a gizmo drag, a scrub of a number, a session in the colour picker) undoes as one step. Edits
address entities by their stable ids, so undoing a delete restores the very same entities, in their places, and
later edits still apply. The window title marks unsaved changes, and closing the window, the project or the environment
asks whether to save them.

## Unsaved work after a crash

Every 30 seconds, or as often as Preferences say, an environment with unsaved changes, with any ground it sculpted and
foliage it painted, is kept in the project's cache (`.dittocode/recovery`), written again only when it has changed. Saving the changes or dropping them
forgets it. When dittocode ends without either, as in a crash, it starts again in that environment, untitled or not, and
asks whether to restore the changes: they come back as unsaved changes with a fresh undo history, and closing the
question restores them too, since that loses nothing. Work kept by one session is never dropped by another unasked.

## Inspector

The inspector reads each component's schema from its typed property delegates (see [game code](game-code.md)), so
game code's properties appear typed without annotations: numbers scrub by dragging and fill like sliders when they
have a range, vectors show their axes in colour, rotations edit as Euler degrees, colours open a picker with HSV,
alpha, hex and an HDR intensity, enums are drop-downs, asset references open a searchable picker of the assets that
fit, and required assets left empty are marked. The picker shows each asset's thumbnail and folder, finds by name or
folder, and takes Up, Down and Enter. Add component searches every registered type; Escape clears the search first,
then closes.

A value moved away from what its component starts with has a button back to the default at the end of its row, and
right-clicking a property's name offers that, its prefab's value on an instance, and copying or pasting the value as
text. Fields follow their values as undo, redo or the running game change them.

Each component's menu, on its header's ⋯ button or a right-click on its header where the click lands, resets it to its
defaults, copies it, pastes a copied component's values onto it or adds the copy as a new component, moves it up or
down among the entity's components, or removes it; each is an undo step. The transform's header opens its own menu
the same way.

With several entities selected, the inspector edits them together: the components all of them have, each property
set on every one as a single undo step, and the transform axis by axis, so typing a height lines them all up while
each keeps its own place across. A dot after a label marks values that differ between them.

## Assets in the inspector

Asset fields in the inspector have a button that shows their asset in the asset browser, its folder open and the asset
picked. Picking an asset in the asset browser shows it in the inspector: what it is and where, with a button to open an environment,
or to add a model to the environment or [place it by clicking](#placing-models). A post-process profile edits there: each parameter's box sets it or leaves it to the
volumes beneath, its value greyed while it is left, and scrubs like any number; once the profile sets exposure's mode,
the other mode's settings grey out; each group's menu sets or clears all of its values; and its post materials list
in order with their weights. Every
change shows at once in both views, is a named undo step, and is saved with the environment, or dropped with it. The asset
browser makes new profiles, and the Entity menu makes a volume to apply one.

A model shows what it holds (triangles, vertices, skeleton, animations and its file's size) and its material slots, by
the names its file gives them, each with the material it draws with wherever an entity drawing the model sets none for
that slot: its default, as an Unreal mesh's material slots are, or the standard material while it has none. A default
set or cleared there shows at once wherever the model draws, is a named undo step ("Set Walker.gltf's cloth material"),
and is saved into the model's meta with the environment, or dropped with it.

A material shows what it is, as Unreal's material instance editor and Unity's material inspector do: what it draws (a
surface, a post-process pass, the terrain or grass), its Slang shader, and for a surface its shadow shader, two sides
and translucency; then every parameter its shader declares, read from the compiled shader's reflection: under its
constant buffer's name the fields its shader groups nowhere, then each group a `[Group("Wind")]` puts fields and
textures in, by name, then the textures in none. A field is a colour where marked `[Color]` (or, in a shader that
marks none, as imported ports, three or four numbers named color, colour or tint), a box for a bool, a whole number
for an integer, a number filling like a slider within a field's `[Range(min, max)]`, or a number for each of two to
four, the material's own `range` and `color` lines, as an imported port keeps its sliders and colour pickers, winning
over the shader's; a field it does not set shows the shader's zero, with an arrow to clear one it sets; a texture has
a picker, white where none is given. Each change is a named undo step
("Set Glow's color"), a scrub one step however long; the button beside a shader opens it in the [shader editor](#shader-editor); every view draws the change at once, new values in place without
a flicker, its tile and the
inspector's picture show a sphere wearing it as it now stands, and the environment's save writes it into the
`.material`. A surface material's thumbnail is that sphere, cached as a model's is.

The material editor opens a material as a document of its own, as Unity's and Unreal's material editors do: from
its tile, double-clicked or picked and Enter pressed, Edit material in its menu, or Open in the material editor in the
inspector. Its tab sits in the tab bar beside the environment's, an unsaved one wearing a dot. Its preview fills the
document, the material worn by a sphere, a cube or a plane, or by one of the project's models wearing it, lit as the
open environment is or as a product shot is, a drag turning round it and the wheel bringing it nearer; beside it stands
the material as the inspector shows it, each change the same named undo step drawing at once in the preview and every
view. Its toolbar says where it lies, shows it in the inspector and saves it alone; the environment's save writes it too.

A texture shows how it imports, as Unreal's texture editor and Unity's import settings do: whether its colours are
sRGB (off for normals, masks and roughness), its compression (automatic, BC1, BC3, BC4, BC5 or none), whether it
streams, and its maximum size, the project's texture size limit unless it names one of its own, above or below; then
its image's size, what it ships at so, and its file's size. Each change is a named undo step ("Set rock.png's max
size"), loads the texture anew in every view at once, and is saved into its meta with the environment; import lines
it does not know are kept.

A motion set edits there too, as Unreal's pose search database and schema editors do: its skeleton; its databases,
each with its schema, continuing-pose and looping biases and its clips, a clip opening to its range, mirroring
(as it is, mirrored or both), reselection and cost bias, and closed showing those it changes; and its schemas, each
channel a line saying what it compares, opening to every setting its kind has, with the skeleton's bones and the clips'
curves to choose from. Databases and schemas are renamed in place (databases follow a schema to its new name), moved,
duplicated and removed from their menus; a clip is added by picking it or dropping it from the asset browser; a new
schema can be the sample's locomotion schema on the set's own pelvis and feet. After each change the set builds again
off the interface's thread and says how many poses each database holds, or what stops it building, such as a clip
that is missing or on another skeleton. A set of databases the tools built beforehand is made editable with a
button. Every change is a named undo step saved with the environment, and the test character, walking with the set, walks
with the change at once. Choosers are plain Kotlin, as the brief asks of animation logic, so they have no editor of
their own: an animator's live view while playing names the databases its chooser picked each frame.

## Shader editor

The shader editor is the IDE module's (`dittocode-ide`, see Modules); without it, a shader opens in the outside code
editor. A shader asset (`.slang`) opens as a document, its tab in the tab bar beside the environment's, when it is
double-clicked or picked and Enter pressed in the asset browser, chosen as Edit shader from its menu, or opened from a
material's shader button, as Unity's and Godot's shader editors open theirs. An unsaved one wears a dot on its tab where
its close button shows; its toolbar says where it lies and saves it; its code
is coloured as Slang (keywords, types, numbers, strings, comments, attributes and directives), with line numbers and
the caret's line lit. As typing rests, slangc, the pinned compiler, checks the text unsaved, its imports resolving as
the shader's own do: each error and warning is underlined where it lies, said at the end of its line and marked by
its line number, red or amber, and listed below the code, where a click goes to it, opening the module it lies in when
that is another of the project's. A module, with no entry points of its own, is checked as one. The status line under
the code says where the caret is, how many errors and warnings there are, and whether the shader is saved. Checking
goes on with the shader behind another tab.

The views draw a shader as it is typed, unsaved, as Godot's shader editor does: each time slangc finds no error in the
text, every view, the game view and thumbnails included, compiles it in memory and remakes only the materials made from
it, each drawing on as it was until its remake is ready, so nothing flickers or stops; text with an error leaves them
drawing the last text that had none. A module's unsaved text draws too: every shader importing it, however deep,
compiles with it in memory, from a scratch copy of the shader files it reaches, so nothing is cooked until it is saved.
A shader or module saved, or changed on disk, remakes the materials made from it and from every shader importing it.

Beside the code, in the left pane while a shader is in front, the shader's preview draws it as the views do, as
Unreal's material editor and Godot's shader editor show theirs: a material drawing with the shader, worn by a sphere, a cube or a plane, or by one of the project's models
wearing that material in a slot of its own, standing on the environment's ground. It offers the project's materials
naming the shader as their shader, shadow or colour shader, then those whose shaders import it, however deep, so a
module, the project's or one of the engine's, is seen in what it draws; a shader no material names is worn by a material
of the preview's own, with no values. It is lit as the open environment is, its sun, sky light, post-processing
everywhere and weather copied in, so a material looks as the game shows it, or, by choice or where the environment has
no sun, as a product shot is, as thumbnails are; time runs, so what moves with the wind sways, until it is paused. A
drag turns round what it shows, the wheel zooms, and the line beneath it says what it draws: the text as typed, the last
text without errors, a material still compiling, or why the standard material stands in.

Completion knows what the shader sees: its own declarations, then those of every module it imports, however deep,
the project's and the engine's (`render.material` and the rest), found as slangc finds them. It opens as a name is
typed, after a dot, or with Ctrl+Shift+Space, offering the locals and parameters in scope, the shader's and its modules'
types, functions, globals and constants, and Slang's keywords and types; after a dot, the fields and methods of
what stands before it, resolved through a chain of them (`inputs.lighting.view.` offers the view's members), or a
vector's components. Each offer says what it is and its type or signature; Up and Down choose, Enter or Tab puts it
in place of what was typed of it, and Esc closes it. F12, or Ctrl and a click, goes to where the name under the caret
was declared: in the shader, or in the module it lies in, opened beside it; on an import, to the module it names. One
of the engine's own modules opens to read, marked with a lock, and is never changed from the editor.

Its code is drawn by the IDE module's own code editor, which lays out and draws only the lines in sight, each shaped
once while it stands, and reads its colours a line at a time, re-reading after a key only as far as the change reaches:
a shader of 87,000 lines opens in about 13 ms and a key reaches the screen in about 1.6 ms, where the text field it
replaced could not open it at all. Its keys are a code editor's, as VS Code and JetBrains IDEs share them: the arrows,
Home (to the line's code, then its start), End, Page Up and Down and Ctrl+Home and End move, Shift selecting and Ctrl
going by words; Ctrl+Alt+Up and Down, or Alt and a click, add a caret, and Alt+J adds the next place the selection's
text stands, every caret typing at once; Enter keeps the line's indent and steps in after an opening bracket (between a
pair, the closing one goes down a line of its own); Tab and Shift+Tab indent and outdent; Backspace in a line's indent
steps back to the stop before; brackets and quotes close as they are typed and are typed over; Ctrl+/ and Ctrl+Shift+/
comment lines and blocks; Ctrl+D duplicates lines, Ctrl+Shift+K deletes them and Alt+Up and Down move them; Ctrl+C and
Ctrl+X with nothing selected take the whole line, which Ctrl+V puts back above the caret's. Double and triple clicks
select words and lines, a drag selects, and the line numbers select lines. Matched brackets, the caret's line and the
indent guides show as IDEs show them. Each typed word, paste or command is a named undo step ("Typing", "Comment
lines") that the History panel lists and Ctrl+Z and Ctrl+Y take. The editor's shortcuts that act on the environment,
such as Delete, F or Ctrl+D, do nothing while the code has the keyboard; quick search, play and the like still work.

Code is drawn in the code theme chosen at the toolbar's palette button, which every code editor shares: dittocode's
own, every scheme the person's JetBrains IDEs keep (IntelliJ IDEA's, Rider's), their VS Code as their settings.json
makes it, VS Code's installed themes, or one imported from a file: a JetBrains scheme (`.icls`), a VS Code theme, or VS
Code settings, whole or a fragment. Each colours code as its own IDE does. A JetBrains scheme is read as IntelliJ IDEA
2025.3 reads it, building on Darcula or the light Default (which dittocode carries, with what the Kotlin, YAML and
Markdown plugins add), each kind of text falling back as JetBrains' do; code is read as IntelliJ's lexers read it.
Under a VS Code theme, code is read through the TextMate grammars VS Code uses (the person's own VS Code's where it is
installed, else dittocode's copies of VS Code's, the Kotlin extension's and the Slang extension's), by a port of VS
Code's own tokenizer whose colours match VS Code's character for character, the theme's rules and the person's
`editor.tokenColorCustomizations` styling them, and its font, size and line height taken from their settings.

Ctrl+S, or the save button at the end of its tabs, saves the shader shown, in the line breaks its file had. Until then its text is among the environment's unsaved work: the title shows an asterisk, saving the
environment saves it too, the save prompt names it when the editor closes or another environment opens ("Save
changes to Main and glow.slang?"), dropping the environment's changes drops it, and it is kept safe from a crash and
offered back with the rest. A shader changed on disk, as by git, reads again unless it has unsaved text here, which
saving then puts in its place; one deleted closes.

## Code editor

The same code editor opens every text file a project has, each in its language: the text files among its Data and
Other assets (JSON, YAML, Markdown, Kotlin, Rust, text) open as documents when double-clicked, and any other file,
as its game code in `src`, from the asset browser's menu (Open a file in the code editor…). Kotlin, JSON and YAML are
coloured as IntelliJ IDEA's lexers read them, and Rust and Markdown through their TextMate grammars, under any code
theme; Slang as the shader editor colours it. An asset's unsaved text is among the environment's unsaved work, as a
shader's is; a file that is no asset saves to its file, and never over a change another program made to it since it
was read. Its status line says where the caret is, how many carets there are, whether it is saved, its line breaks
and its language.

## Prefab instances

Any environment can be placed in another as a linked instance: drop it from the asset browser into the environment
view, or use Add to the environment in its inspector. The instance's entities show in the hierarchy in the prefab
colour, the instance under its environment icon, and follow the prefab: change the prefab, save it, and every
instance in the open environment takes
the change. What is changed on an instance's entity, its name, place or a component's value, shows in the prefab
colour in the inspector, with a button to put it back as the prefab has it, and is all the environment file keeps of the
instance. The instance's bar in the inspector shows its prefab in the asset browser, opens it, reverts every change at
once, or unpacks the instance into ordinary entities, each an undo step; or, once confirmed, applies the instance's
changes to the prefab and saves it, so every instance of it, in every environment, takes them. Changes on what prefabs
within it made, and references to entities outside the instance, stay on the instance.

An instance's entities go only with their instance: deleting or moving one of them asks for the instance to be
unpacked first. Components can be added to them or taken off, the added ones marked as such and the count of those
taken off shown in the entity's bar; entities added beneath them are the environment's own. An environment that holds the open
environment, however deep, cannot be placed in it.

## Copy and paste

Copying entities puts environment text on the clipboard, so a selection pastes into another environment, another project or a
text editor alike, and an agent can paste entities it wrote.

## Play mode

Play (Ctrl+P) runs the open environment as the game would, in a copy of its world with the game's services set up: the
environment view, hierarchy and inspector show the running game, values live, and the hierarchy follows the entities the
game makes, destroys, moves and renames. A coloured frame around the work area, in its own place so nothing moves as
play starts and stops, "Playing" in the toolbar, and a banner over the inspector saying that changes made now are
undone when the game stops make it unmistakable. The toolbar's play controls are one set, each always in its place
and enabled only while it can act, so nothing moves as play starts and stops: play, which becomes stop in its place,
pause, step, how many play, the game's clock, and saving and loading the game. Pause (Ctrl+Shift+P) and step advance
one fixed step at a time. Beside them the game's clock shows its time as behaviours and tasks see it, and says when it is paused or runs faster
or slower than real time: tasks waiting with `delay` wait in this time, so they stop with it. Edits
made while playing go to the copy and are thrown away on stopping, so the edited environment is never touched by a run.

The game view takes the keyboard as Play brings it forward, and with a click, as a game's window takes it, and Escape
gives it back. While it has the keyboard the game reads its keys, mouse buttons and wheel, and the gamepads too, read
as the runtime reads them (on macOS the editor reads no pads); the pointer's place it reads whenever the pointer is
over it. While the game asks for the pointer (`Input.capturePointer`), as a camera with mouse look does, the view
takes it as Unreal's play in the editor does: at once as Play brings the view forward, and after that with a click
into the view. Taken, it is hidden and confined to the view (on Windows by the system, so no move however fast takes
it out), its motion turns the camera however far it goes, and the game reads it over its frame. Escape, which gives
the keyboard back, and stopping let it go; so does Shift+F1, which frees only the pointer, until the next click. The
game asking no more lets it go until it asks again. While the game is
paused, or its time holds as its characters load, what the views take is dropped, as a game drops input given while it
loads: resuming, or a step, reads only what came after, and a key still held reads held, not pressed.

While the game plays, Save the game (Ctrl+F5, or its button beside the clock) saves it as the game's own saves are made
(`World.saveGame`, see [save games](game-code.md#save-games)): its entities, time, random numbers and every save section, the
environment's ground among them, into the editor's quick save in the project's cache, apart from a player's saves.
Load the game (Ctrl+F9) puts the quick save back into the game playing, its entities as they were and their
behaviours starting again, saying in the console what did not load; its button says when the save was made. Ctrl
leaves F5 and F9 to the game.

Beside step, the players choice says how many play: one plays the game single-player; two to four play it online, as
Unreal plays several in the editor (see [multiplayer](game-code.md#multiplayer)). The game view's player hosts it, its
world the server that decides the game; each other player is a client of it, connected in memory, in a world of its
own that loads the same environment and mirrors what the server shares. While it plays online, each other player's
game is a tab of its own in the tab bar, named after the player ("Player 2"), and takes keys for that player as the
game view takes them for the host, so a client's input reaches the server as its intents do online; it floats in a
window of its own from its tab, to see two players at once, and its tab goes as play stops.
The preferences' network latency delays every message between the players that long, one way, to see the game as a
network that far away would bring it: the Players view's own player answers at once through prediction, while the
others glide in a little behind; how many play says the latency in its tip while the game plays.

A selected character shows what its animation is doing as it plays. Its animator's inspector gains a live view, read
ten times a second: what drives the base pose and the clip that shows, a playback over it, motion matching's
database, cost, jumps and play rate with its blend stack, which feet are planted, and its stride, turn and look warps.
The environment view draws its predicted trajectory, the path motion matching steers by (the motion trajectories overlay).

## Game code, live

The editor compiles the project's game code when the project opens and again whenever a file in `src` changes, with
the Kotlin compiler running inside the editor. Each build loads beside the engine in a class loader of its own; the
open environment passes through its text into a world made with the new types, so its values, ids and undo history survive
the swap, and the game's components appear in Add component at once. Edits store values as environment text for exactly
this reason.

While the game plays, a build that changes code only inside methods swaps into the running game at once: the JVM
redefines those classes in place (the editor runs with its own agent, `dittocode-hotswap.jar`), so the same objects,
values and running tasks carry on with the new code from their next call. A build the JVM cannot swap in place, or
should not, waits, and the console says why: a class gaining or losing a field or a method, or changing what it
extends; a class's static values set up differently, as they would keep their old ones; a suspend function changing,
as calls waiting in it would resume in the wrong place; or a lambda or an anonymous object changing along with the
code that makes it, as they are named by their place and one the game already made could run another's code. A
lambda's own code changing swaps. Static values a function sets up keep the values they were given when that function
changes, until play starts again. Components the swapped code registers are learnt when play stops. A build that
cannot swap reloads into the game at once, keeping it as a save keeps it: the game is saved, the new code loads, play
starts again and the save loads into it, so its entities, their ids and every property's value, its time and random
numbers, the environment's ground and the bodies' motion carry on, while behaviours start again, their own fields and
running tasks afresh; a property the new code no longer has is said in the console. With Preferences ▸ Reload changed
game code while playing off, the game plays on with the code it had, the toolbar says new code waits, with a button
that reloads it into the game so, and stopping loads it. A build with errors leaves the last good one loaded, lists each error with its file and line in the
console, and shows in the toolbar.

### Changed on disk

Nothing another program writes, as git or an agent editing the environment open here, is written over unseen. The
open environment, an asset edited in the inspector or the material editor, and a heightfield or foliage painted with
the tools each keep what their file held when the editor read it. One changed on disk with nothing unsaved here
reloads, the environment as one step undo takes back ("Undo reload Main"). Changed on disk while it has unsaved
changes here, it asks, in a window of its own, whose to keep: Reload takes what is on disk, the environment as a step
undo takes back; Merge keeps both, entity by entity and within an entity field by field and component by component, a
material or profile line by line, and where both changed one thing keeps the change made here, saying so in the
console; Keep mine saves the changes made here over what is on disk. Until one is chosen, saving leaves that file as
the other program wrote it, and says so; Decide later puts the window aside until the next change or save. A change
made while the game plays is seen as it stops. Heightfields and foliage, which do not merge, offer Reload and Keep
mine.

## Preferences

Edit ▸ Preferences (Ctrl+,) holds the person's own choices, kept in their configuration folder across projects and
applied as they change: the code editor console messages open game code in (Automatic, which names what it found,
IntelliJ IDEA, Visual Studio Code or the system's choice); how often unsaved work is backed up, or never; the
interface size, from 80% to 200% of the size the system sets, which Ctrl and = or - also change anywhere, and Ctrl+0
puts back; whether the editor rests while another program has the keyboard and the game is not playing, drawing its
views five times a second rather than every frame, as it does unless turned off; whether the window's own buttons, in
its title bar on Windows, stand as far apart as Windows spaces its own or, as they start, closer; the environment
view's field of view and
the size of its gizmos; and whether playing brings the game view forward, as Unity's does, stopping bringing back
what was in front. A preference changed from how dittocode starts says so, with its own way back, as the inspector's
values do, and Reset this page, at the top of each page, puts the whole page back.
Every window draws at the interface size, its menus and popups too, and windows open as large as their content then
is; the engine's views keep drawing at the screen's own pixels.

Its Keyboard page lists every command with the keys that run it, found by what it does or by its keys. Clicking a
command's keys takes the next ones pressed in their place, Escape leaving them be; keys another command had move to
this one, and the page says which lost them. A command can be left without keys, its menu still running it, or put
back to its own, offered on the row under the pointer and on a changed row, and Reset this page puts back every one.
Menus, tooltips, quick search and the shortcuts window (F1) show
the keys as they are. Only the keys that differ from dittocode's own are kept, in a `keymap` file in the configuration
folder, a line such as `duplicate = Ctrl+Shift+D` for each. Gestures, Escape, the brushes' `[` and `]`, the bookmarks'
numbers and flying's W A S D keep their keys.

## Project settings and export

File ▸ Project settings edits the project file with the inspector's controls, and the project's export targets: each a
way to export the game for one kind of device, with settings of its own, such as a handheld's smaller texture size
limit, added by name, edited and deleted there, each written to its `targets/<name>.target` at once.

File ▸ Export game, or Export game in quick search, opens the export window: what to build for, the project's own
settings or one of its targets, and the folder the build goes into, beside the project by default. Export checks,
builds and packages the game, then smoke-tests it headless, each step showing as it goes; once it has, the window says
what came out and plays the build, shows its folder or exports again. See [projects](projects.md#export-targets).

## Agents

The editor accepts a project path, so an agent can open one directly, and a few options let it look at the editor:

```
dittocode <project> --capture <png> [--capture-delay <ms>] [--capture-frames <count>] [--select <entity>] [--frame <entity>]
    [--tool <tool>] [--import-heightmap <png>] [--inspect <asset>] [--shader <asset> [--shader-change <text>=><text>] [--shader-complete]] [--material <asset>] [--document <asset>] [--preview-post <material>] [--no-post-materials] [--frame-as-preview <entity>[,...]] [--place <model>]
    [--open <environment>] [--play] [--players <count>] [--latency <ms>] [--show <panels>] [--dock <panel>:<dock>[,...]] [--pop-out <panels>] [--export <folder>] [--command <commands>] [--search <query>]
    [--preferences] [--preferences-page <page>] [--project-settings] [--menu <title>] [--asset-menu <asset>] [--interface-size <percent>]
    [--draw <view mode>] [--field <field>] [--look <side> [--section <before>,<beyond>]] [--drag <from>:<to>] [--drag-asset <path>@<x>,<y>]
    [--click [right ]<x>,<y>[;...]] [--hover [click ]<x>,<y>|key <key>|wait <s>[;...]] [--keys <keys>] [--player-keys <keys>]
```

`--capture` saves the window's contents after the delay (4 s by default) and quits, starting from the default
layout and leaving the person's layout, recent projects, last environments and preferences untouched. It keeps no unsaved work for recovery and offers
none back, so work a person had kept waits for them as it was. Its windows
never take the keyboard from whoever is typing elsewhere, except to stage quick search, and draw every frame as the
editor does in front. `--capture-frames` saves that many frames a little apart, the further ones as `<name>-2.png` on,
to see flicker; `--select`
selects an entity first, `--frame` selects one and frames it as F does, `--tool` picks a tool by name (move, rotate, scale, select, a terrain tool such as raise or paint, an environment
brush such as frost or trample, or `character`, which sets the test character down in the middle of the view), `--inspect` shows an asset in the inspector by its path under the assets
folder, `--shader` opens a shader in the shader editor by its path under the assets folder, `--shader-change`
changes its text as typing would, unsaved, to see what slangc says of it, such as `--shader-change s.baseColor=>s.baseColour`,
and `--shader-complete` opens completion where the change leaves the caret, `--material` opens a material in the
material editor by its path under the assets folder, `--document` opens any asset in the document its module gives its
kind, as a double-click does, such as `--document plants/birch/birch.plant`, `--preview-post` picks the post material
previews draw through, as their picker does, `--no-post-materials` draws the environment view's post-processing without
its materials, as previews draw it by default, `--frame-as-preview` looks at entities as a preview first looks at what it
shows, from the same side and height and through its field of view, to set them beside a preview of them,
`--import-heightmap` imports a heightmap into the selected terrain, as its Import button would, `--place` starts placing a model, named so or as a built-in mesh such as `cube`, `--open` opens another of the
project's environments by its path under the assets folder, such as `--open environments/Online.env`, `--play` starts
play mode, with `--players` playing that many online, such as `--players 2`, and `--latency` delaying their
messages that many milliseconds each way,
and `--show` brings panels to the front by their titles, such as `--show profiler,console`, `--dock` moves panels to
another dock, a pane or a half of one, such as `--dock profiler:right_lower` or `--dock console:bottom_right`, a document
such as the game floating instead, and `--pop-out` floats panels in windows of their own and docks them back a moment
later, as closing their windows does, such as `--pop-out game`, and `--export` exports the game into a folder from the
export window, saving the window beside the capture as `<name>-export.png` once it has, which wants a capture delay
long enough for the export; showing the environment view
keeps it in front as the game plays, as turning off the preference to bring the game view forward does. `--command` runs
commands by their titles in the keyboard preferences, as their keys do, such as `--command "Environment view stats"`.
`--search` opens quick search with a
query typed, `--project-settings` opens the project settings and export targets, saved beside the capture as
`<name>-settings.png`, `--preferences` opens the preferences, saved beside the capture as `<name>-preferences.png`, at a page
with `--preferences-page keyboard`, and
`--menu` opens one of the hamburger's menus by its title, such as `--menu Entity`, `--asset-menu` shows an asset in the
asset browser by its path under the assets folder with its right-click menu open at its tile, such as
`--asset-menu environments/Main.env`, and `--interface-size` draws the editor
at one of the interface sizes, such as `--interface-size 125`, `--field` shows an environment field on the ground, such as `--field wind`, and `--draw` draws the environment view another way, such as
`--draw wireframe` or `--draw "lighting only"`, and `--look` looks from a side without perspective, such as `--look top`, which `--section` cuts to a slice,
metres before and beyond what the view looks at, such as `--look top --section 1.5,3`.
`--drag` drags across the environment view with the left button, as the mouse would, from where one world point shows to
where another does, such as `--drag 5,0,-8:9,0,-4` to drag a selected outline's corner, or `--drag "ctrl 5,0,-8:5,0,-8"`
to Ctrl+click it, and `right` uses the right button, as `--drag "right 0,1,-3:0,1,-3"` opens the view's menu on what
stands there; it comes last, once the rest is staged. `--drag-asset` holds an asset from the browser mid-drag
over a point of the window, given as fractions of its width and height, such as
`--drag-asset characters/Walker.gltf@0.05,0.2`, to see what would take it there. `--click` clicks the window where a
capture shows a point, given as fractions of the capture's width and height, such as `--click 0.9,0.25` to open what
stands there or `--click "right 0.05,0.3"` for its right-click menu, several apart by `;`; its events go into the editor
as the mouse's would, and the real mouse stays where it is. `--hover` moves the real pointer over a point of the window,
given as for a click, and saves the window every 150 milliseconds as it rests there, as `<name>-hover-<n>.png`, to see
what hovering does, its tip and highlight; several steps apart by `;` are taken in turn: a point to move to, `click`
before one to press the real left button there, as `--play --hover "click 0.5,0.5;0.8,0.5"` takes the pointer for a
game's mouse look and turns its camera, `key` and a key's name to tap that real key, as `key ESCAPE`, held with any
of `ctrl`, `shift` and `alt` named before it, as `key ctrl P`, or `wait` and
seconds to wait that long first, as `wait 12`, for something outside the editor to happen. After each
step the console says where the pointer is, which a view holding it may have kept from where it was sent. It moves
and clicks the system's own pointer and taps its keys, so it is for a machine nobody is using. `--keys` taps keys into the game view as the game plays, by
their names, a moment before the capture, with pauses between them given in seconds, such as `--play --keys "SPACE
8s"` to see what a dropped marble did eight seconds on, a key with a time is held that long while the rest goes on,
such as `RIGHT:3s`, and `--player-keys` taps them into the Players view's game, a client's, at the same time; the real
keyboard is left alone. They stage the mouse too: `POINTER@0.7,0.3` moves the pointer to that share of the view's width
and height, and `MOUSE_LEFT@0.7,0.3:1.5s` holds the left button there that long (`MOUSE_RIGHT`, `MOUSE_MIDDLE`). The editor ends with status 0 once the
capture is saved, 1 when it could not be, and 2, before opening anything, for a capture path that cannot be a file.
Through Gradle the same switches are the system properties `dittocode.editor.capture`,
`dittocode.editor.captureDelay`, `dittocode.editor.captureFrames`, `dittocode.editor.select`, `dittocode.editor.frame`,
`dittocode.editor.tool`, `dittocode.editor.importHeightmap`, `dittocode.editor.inspect`, `dittocode.editor.place`, `dittocode.editor.open`,
`dittocode.editor.play`, `dittocode.editor.players`, `dittocode.editor.latency`,
`dittocode.editor.show`, `dittocode.editor.command`, `dittocode.editor.search`, `dittocode.editor.preferences`,
`dittocode.editor.preferencesPage`, `dittocode.editor.menu`, `dittocode.editor.assetMenu`,
`dittocode.editor.interfaceSize`, `dittocode.editor.draw`, `dittocode.editor.field`, `dittocode.editor.look`,
`dittocode.editor.drag`, `dittocode.editor.dragAsset`, `dittocode.editor.click`, `dittocode.editor.keys` and
`dittocode.editor.playerKeys`.
Everything else an agent needs works without the editor, through the command line and the Kotlin API.
