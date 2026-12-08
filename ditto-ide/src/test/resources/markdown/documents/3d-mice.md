# 3D mice

3D mice (3Dconnexion's SpaceMouse line and other six-axis devices) move the editor's environment view: the view
itself, or in Four views the planar view under the pointer. Module `moonshine-motion-devices` reads the devices; the
editor's `MotionNavigation` moves the view; Edit ▸ Preferences ▸ 3D mouse sets how.

Status: built and unit-tested without a device. No 3D mouse has been tried with it yet, so which way each axis turns
on real hardware is unconfirmed; every axis can be reversed on the preferences page.

## Reading the devices

A 3D mouse is a HID multi-axis controller: a top-level collection on usage page 1 (Generic Desktop), usage 8, with
up to six values (usages X, Y, Z, Rx, Ry, Rz) and buttons on the button page. moonshine reads any such device the
generic way on each system, and goes through a vendor's own path only where the generic one cannot read the device.

| System | Generic | Vendor fallback |
|---|---|---|
| Windows | Raw input: a message-only window on its own thread registers for usage page 1, usage 8 (`RIDEV_INPUTSINK`, `RIDEV_DEVNOTIFY`); reports are read with Windows' HID parser (`HidP_GetUsageValue`, `HidP_GetUsages`) from the device's preparsed descriptor. 3Dconnexion's driver leaves raw input to every program, so its devices come this way. | None needed. |
| Linux | hidraw: each `/sys/class/hidraw/*/device/report_descriptor` (readable by anyone) is parsed (`HidDescriptor`), and the multi-axis controllers' `/dev/hidraw*` nodes are read, one thread each. Looked for again every 2 s. | spacenavd, through its socket (`SPNAV_SOCKET`, `socket` in `/etc/spnavrc`, `$XDG_RUNTIME_DIR/spnav.sock`, `/var/run/spnav.sock`), only while a six-axis device is connected whose hidraw node cannot be read and none is read; let go again once one is. Protocol 0: 32-byte events, eight native-order integers. |
| macOS | IOKit's HID manager, matching usage page 1, usage 8, opened without seizing; raw input reports are parsed with the device's own report descriptor, as on Linux. | 3Dconnexion's driver (`/Library/Frameworks/3DconnexionClient.framework`), when it is installed, for 3Dconnexion's devices only, because it holds them; IOKit then leaves those to it and reads every other device. Registered by the program's executable name, it delivers only while the program is in front. |

Nothing is sent to the system: the devices are only read, and the Windows window is never shown and never takes focus.
Devices are read whichever program is in front; the editor moves a view only while that view's window is in front.

### Linux permissions

`/dev/hidraw*` nodes belong to root. Give 3Dconnexion's devices to the person at the seat with a udev rule, for
example in `/etc/udev/rules.d/70-3d-mice.rules`:

```
KERNEL=="hidraw*", ATTRS{idVendor}=="046d", ATTRS{idProduct}=="c6[0-9a-f][0-9a-f]", TAG+="uaccess"
KERNEL=="hidraw*", ATTRS{idVendor}=="256f", TAG+="uaccess"
```

then `sudo udevadm control --reload && sudo udevadm trigger`. Without the rule, running spacenavd also works.

## Axes

Every source is turned into one frame, the view's: push x to the right, y up, z towards the person; turns about
those axes, positive anticlockwise seen from the axis' positive end. Full push or turn is about 1.

| Source | Device frame | View push | View turn |
|---|---|---|---|
| HID reports, 3Dconnexion's macOS driver | x right, y towards the person, z down | (x, −z, y) | (−rx, rz, −ry) |
| spacenavd | x right, y up, z away | (x, y, −z) | (−rx, −ry, rz) |

3Dconnexion caps go about ±350 whatever their descriptors say, so their values are divided by 350; other devices
are scaled by their descriptor's logical range (an unsigned axis rests in the middle of it).

## Moving the view

- **Object mode** (default): the cap holds the scene. Push right and the scene goes right; pull the cap towards you
  and the scene comes closer (zoom); twist and tilt and the scene turns about the view's pivot.
- **Camera mode**: the cap is the camera. Push right and the camera goes right; push away and it goes forward; twist
  and tilt and it turns where it stands.
- The horizon stays level: twisting about the line of sight (rz) turns nothing.
- The Four views planar views only pan and zoom, in either mode. The environment view looking from a side without
  perspective pans and zooms the same way; a turn takes it back to perspective, as orbiting with the mouse does.
- A cap held pushed as the editor's window comes in front moves nothing until it has been at rest once.
- Button presses are counted by the reader, so a tap shorter than a frame still counts; presses made while the editor
  is behind another program are dropped.
- Pace follows the view: a full push pans 0.8 of the view's height a second, zooms by e 1.6 times a second, and turns
  1.8 radians a second, times the Speed preference. A dead zone of 4% of the cap's travel keeps a resting hand still;
  past it the response grows from gentle to full.
- Preferences: mode, speed, turning on or off, panning and zooming on or off, strongest axis only, and reversing each
  axis.

## Previews

An asset's preview (a material's, a plant's, an extension's engine view) under the pointer takes the device instead of
the environment view: turns go round what it shows and push and pull bring it nearer or further, object or camera mode
as set; pushes across do nothing, as a preview does not pan. With no environment view showing (an asset's own tab, the
plant app) the preview the pointer was over last takes it. The button set to frame the selection puts the preview back
as it starts.

## Buttons

3Dconnexion's devices name their buttons (Menu, Fit, Top, Front, Right, Roll, 1 to 10, Esc, Shift, Rotate, Dominant,
Faster, Slower and the rest), numbered as 3Dconnexion's driver numbers them (`MotionButton`). Older models send their
buttons as bits, mapped to names per model (`MotionModel`); newer ones (SpaceMouse Enterprise)
send the names themselves in report 0x1C, and those held long in report 0x1D: held long, Top is Bottom, Right is
Left, Front is Back, a roll, spin or tilt goes the other way, ISO 1 is ISO 2, and a view button (V1 to V3) keeps the
view instead of going to it. Other devices' buttons are numbered: HID button 1, 2 and so on.

| Button | Does |
|---|---|
| Fit, HID button 2 | Frame the selection |
| Top, Bottom, Front, Back, Left, Right | Look from that side, without perspective |
| ISO 1 | Look from above the front right, with perspective |
| ISO 2 | See with perspective |
| Menu, HID button 1 | Switch between object and camera mode |
| Rotate, Pan/Zoom, Dominant | Turn turning, panning and zooming, or strongest axis only, on or off |
| Plus, Minus | Faster, slower |
| View 1 to 3; held long | Go to the environment's bookmark 1 to 3; keep the view as it |

Every button can be set to any of these, or to nothing, on the preferences page; pressing a button on the device
brings it up there. The device's Esc, Alt, Shift and Ctrl do nothing by default: moonshine never sends key presses to
the system.

## Known gaps

- Untested on a real device, on any system: axis signs are written from public sources, not observed. Windows' reader
  has run against other HID devices and Linux's against a simulated device (`LinuxMotionTest`); the macOS readers,
  IOKit's and 3Dconnexion's driver's, have never run.
- On Windows, 3Dconnexion's driver may also run its own assignments for the editor's window, as it does for programs
  it does not know; moonshine does not register with it.
