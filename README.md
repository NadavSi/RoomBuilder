# Room Builder

Room Builder is an Android app. You measure a space with your phone's camera (ARCore), describe what you want to build, and the app gives you:

- **A parts and cut list**: every piece with its exact length × width × thickness in mm, quantity, material and notes.
- **Sheet cut layouts**: diagrams showing how to cut each 2440×1220 sheet, allowing for saw kerf and edge trim. The optimizer tries 16 packing strategies and keeps the one that uses the fewest sheets.
- **A timber cutting plan** for builds that use sawn lengths.
- **A hardware list**: screws with sizes, hinges, shelf pins, rails, brackets, wall fixings and edge-banding metres.
- **Step-by-step build instructions.**
- **PDF and text export**, plus saved projects.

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

1. **New project → Scan with AR.** Move the phone slowly until it finds the floor and walls. Aim the centre ring at a point and tap **+**, then aim at the end point and tap **+** again. Label the measurement (Alcove width, Ceiling height, …). Tap **Undo** to remove the last point.
2. Measurements labelled *Alcove/Wall width*, *Ceiling height* and *Alcove depth* fill in the build size automatically. The fit clearance (default 10 mm) is taken off widths and heights. You can also pick any measurement from the ▾ menu on each size field, or type sizes in.
3. Describe the build and tap **Make the plan**. If a template matches it's used straight away. Otherwise, or if you tap **Ask Claude**, Claude designs it.
4. Look through the Parts / Cuts / Hardware / Steps tabs, then tap **Share PDF** to take the plan to the timber yard.

## Notes and limits

- AR measuring needs a phone that supports ARCore ([list of supported phones](https://developers.google.com/ar/devices)). Phones with a depth sensor measure walls better. Without ARCore, type the sizes in.
- AR accuracy is about ±1–2 cm. **Check critical sizes with a tape measure before cutting.**
- Ceilings are hard for AR to detect. To measure height, tap a point on the floor at the base of a wall, then a point high on the same wall. Textured walls work best.
- Your API key is stored in the app's private storage on your phone. Claude API usage is billed to your Anthropic account. The default model is `claude-sonnet-5-5` and can be changed in Settings.
- Default materials are 18 mm plywood, 6 mm MDF backs, 3 mm kerf and 45×70 timber in 2400 mm lengths. Change them all in Settings.

## Code map

| Folder | What's in it |
|---|---|
| `ar/` | ARCore session, camera background renderer, centre-reticle hit-testing, measuring screen |
| `engine/Templates.kt` | Offline build templates (parametric parts, hardware, steps) |
| `engine/ClaudePlanner.kt` | Claude Messages API call with a forced `submit_plan` tool for structured output |
| `engine/CutOptimizer.kt` | Guillotine sheet packing (multi-heuristic) and 1-D timber packing |
| `export/Exporter.kt` | PDF (A4, with sheet diagrams) and plain-text export |
| `ui/` | Jetpack Compose screens |
