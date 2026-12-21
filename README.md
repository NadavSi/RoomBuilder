# Room Builder

Room Builder is an Android app. You photograph a space and draw measurements on the photo (or scan it with AR, or type sizes), describe what you want to build, and the app gives you:

- **A 3D view** of the finished build that you can turn and zoom, with an X-ray mode, and **the build drawn into your photo** at true scale.
- **A 3D room**: the room rebuilt as a box from your photos with the build standing in it. Each wall and the floor gets one texture, straightened out of a photo and grown to cover the parts the photo doesn't show, so one photo makes a whole room, to look at from any side. **Erase objects** brushes furniture and clutter out of a photo; the gap is filled from the wall or floor around it.
- **A blueprint**: front, side and plan views to scale, with overall and bay dimensions and part numbers, plus the materials list.

- **A parts and cut list**: every piece with its exact length × width × thickness in mm, quantity, material and notes.
- **Sheet cut layouts**: diagrams showing how to cut each 2440×1220 sheet, allowing for saw kerf and edge trim. The optimizer tries 16 packing strategies and keeps the one that uses the fewest sheets.
- **A timber cutting plan** for builds that use sawn lengths.
- **A hardware list**: screws with sizes, hinges, shelf pins, rails, brackets, wall fixings and edge-banding metres.
- **Step-by-step build instructions.**
- **PDF and text export**, plus saved projects.
- **A printed materials list** in English or Hebrew: tables of the wood and hardware to buy and every part to cut, the build steps (optional), then a to-scale drawing of the cuts on each sheet and timber length (Share → Print materials list…; print it or share it as a PDF). In Hebrew, part names, notes, hardware, woods and steps are translated too: the templates' own words on the phone, and anything else (Claude's names, notes and steps, your own woods) by Claude when you print, through Athena or your API key. The translations are kept, so printing again needs no new request; without Claude those words stay in English.

Plans come from two sources:

- **Offline templates**: bookcase/shelving, cabinet with doors, wardrobe, desk, timber workbench and floating wall shelves. Settings in the idea text are picked up, e.g. "5 shelves", "2 doors" or "no back".
- **Claude**: designs any other idea in plain words, e.g. "window seat with lift-up storage" or "bunk bed for the kids' room". It needs your own Anthropic API key, which you enter in the app's Settings.

## Build the APK

1. Install **Android Studio** (Ladybug 2024.2 or newer).
2. Open this folder with **File → Open** and wait for the Gradle sync to finish. The first sync downloads the Android SDK and libraries.
3. Choose **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
4. The APK is at `app/build/outputs/apk/debug/app-debug.apk`. Copy it to your phone and open it; Android asks you to allow installs from that source.

You can also plug the phone in with USB debugging on and press **Run ▶**.

## Using it

**Measuring from a photo** (works on any phone):

1. Tape an A4 sheet flat to the wall (or know the size of something in the shot – a door, a tile, a length you've taped).
2. **New project → Take photo** (or **From gallery**).
3. Tap **Set scale**, pick what you know, and drag the blue corners onto it. A rectangle reference corrects perspective, so anything on that same wall measures properly even from an angle; a single known length only scales.
4. Drag a finger across the photo to draw a measurement line; a magnifier shows exactly where the end goes. Tap a line to label it (Alcove width, Ceiling height…) or type what the tape says. Pinch to zoom, two fingers to move.
5. **Done** adds the lines to the project's measurements. When you ask Claude, the marked-up photos (up to 3) go with the request, so it can see what's in the way – skirting, sockets, pipes, sills.

Units (mm / cm / m) are in Settings; sizes are shown and typed in that unit, and you can always type one, e.g. `120cm`.

**Measuring with AR** (phones with ARCore only – on others the button is greyed out):

1. **New project → Scan with AR.** Move the phone slowly until it finds the floor and walls. Aim the centre ring at a point and tap **+**, then aim at the end point and tap **+** again. Label the measurement (Alcove width, Ceiling height, …). Tap **Undo** to remove the last point.
2. Measurements labelled *Alcove/Wall width*, *Ceiling height* and *Alcove depth* fill in the build size automatically. The fit clearance (default 10 mm) is taken off widths and heights. You can also pick any measurement from the ▾ menu on each size field, or type sizes in.
3. Describe the build and tap **Make the plan**. If a template matches it's used straight away. Otherwise, or if you tap **Ask Claude**, Claude designs it.
4. Look through the 3D / Blueprint / Parts / Cuts / Hardware / Steps tabs, then tap **Share PDF** (it includes the blueprint and the 3D view) to take the plan to the timber yard.

**Pictures to copy from** (Design tab): seen a staircase, a shelf or a cabinet you like? Add its picture from the gallery (up to 6) and tap it to say what to take from it, e.g. "open treads like these, with a side stringer, in oak". The pictures go to Claude after the photos of your space, marked as not your space: it carries the design over but takes the sizes from your measurements and the materials from your woods. With pictures added, the plan is made by Claude (through Athena or your API key); without either, a template plans it without them.

**Seeing it in your room** (3D tab):

- **In your photo** draws the build into the photo. Tap **Adjust** above the photo for the see-through, turn, tilt and lean sliders; they sit over the photo so you can watch the build while you move them.
- **3D room** needs a photo with a scale rectangle on a wall. The room starts as wide as the photo shows the wall and deep enough to reach where you stood; set its width, height, depth and position under **Adjust**. Each surface is straightened out of the photo that shows most of it, and the rest of it is grown from that part (floorboards carry on, a plain wall stays plain). A photo tilted down a little shows more floor to grow from. Other photos taken with the same scale sheet in the same place can be ticked under **Adjust**; a wall another photo shows better is taken from that one.
- The room is built in the background on the phone. You can leave the app while it builds; when it's done you get a notification ("Your 3D room is ready"), and tapping it opens the project on its 3D room. The app asks to send notifications the first time it builds a room. A room once built opens straight away next time; it's rebuilt only when the room size, the photos used or the erasing change.
- **Erase objects**: brush over anything in the way (a sofa, boxes, a radiator) and turn on **Show result** to check the fill. It works best on plain walls and floors. In the photo view the gap is filled in; in the 3D room the erased part is left out and the surface grown over it.

**Woods** (side menu): the woods and boards you build with: name, sheet or timber, thickness, sheet size or stock length, and the colour it's drawn in. Choose which one is used for main boards, backs, doors and fronts, worktops and wall shelves, and timber; the templates follow that, and Claude chooses from the whole list, mixing them where it suits the piece. Each wood is cut from its own sheet size, so the cut layouts and the shopping list are per wood. To change one part (say, walnut shelves in a plywood bookcase), tap its wood under **Build → Materials**; only woods of the same thickness are offered there, since another thickness changes the part sizes: for that, set the wood on the Woods page and remake the plan.

## Notes and limits

- AR measuring needs a phone that supports ARCore ([list of supported phones](https://developers.google.com/ar/devices)). Phones with a depth sensor measure walls better. Without ARCore, type the sizes in.
- AR accuracy is about ±1–2 cm. **Check critical sizes with a tape measure before cutting.**
- Ceilings are hard for AR to detect. To measure height, tap a point on the floor at the base of a wall, then a point high on the same wall. Textured walls work best.
- Photo measurements are good to a centimetre or two, and only for lines on the same flat surface as a rectangle reference. **Check critical sizes with a tape measure before cutting.**
- Your API key is stored in the app's private storage on your phone. Claude API usage is billed to your Anthropic account. The default model is `claude-sonnet-5-5` and can be changed in Settings.
- Default materials are 18 mm plywood, 6 mm MDF backs, 3 mm kerf and 45×70 timber in 2400 mm lengths. Change them all in Settings.

## Code map

| Folder | What's in it |
|---|---|
| `ar/` | ARCore session, camera background renderer, centre-reticle hit-testing, measuring screen |
| `photo/` | Photo measuring screen: reference, lines, magnifier |
| `engine/Homography.kt` | Perspective correction and photo-line lengths |
| `render/` | 3D view (painter's order by box) and blueprint drawing – the same code draws the screen and the PDF |
| `render/RoomScene.kt`, `RoomSetup.kt` | The 3D room: a box whose surfaces each get one texture, straightened out of the photo that shows most of it |
| `engine/SurfaceSynth.kt` | Growing a surface's texture over the parts no photo shows (block-based, matched to its surroundings) |
| `engine/Inpaint.kt` | Filling erased objects: push-pull smooth fill plus texture copied from a nearby clean patch |
| `data/PhotoStore.kt` | Importing photos upright and the annotated copy sent to Claude |
| `engine/Templates.kt` | Offline build templates (parametric parts, hardware, steps) |
| `engine/ClaudePlanner.kt` | Claude Messages API call with a forced `submit_plan` tool for structured output |
| `engine/CutOptimizer.kt` | Guillotine sheet packing (multi-heuristic) and 1-D timber packing |
| `export/Exporter.kt` | PDF (A4, with sheet diagrams) and plain-text export |
| `work/RoomBuilds.kt` | The 3D room's background build (WorkManager), its saved textures, and the "ready" notification |
| `ui/WoodsScreen.kt` | The woods list and which wood each job uses (`Wood`, `WoodUse`, `MaterialSettings` in `model/`) |
| `ui/` | Jetpack Compose screens |
