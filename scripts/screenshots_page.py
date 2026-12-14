"""Builds index.html for the screenshots folder. Usage: screenshots_page.py <dir> [note]"""
import html, os, subprocess, sys, datetime

CAPTIONS = {
    "01-projects": "All projects",
    "02-menu": "Side menu: projects, ideas, settings",
    "03-ideas": "Ideas list (used as suggestions)",
    "04-space": "Project · Space tab: photos and measurements",
    "05-add-measurement": "Space tab · Add measurement menu",
    "06-design": "Project · Design tab",
    "06b-design-change": "Design tab · Change the plan: say what's wrong (e.g. reach the bunk ledge) and Claude revises it; a size check flags a plan that came out the wrong size",
    "07-design-ideas": "Design tab · idea suggestions dropdown",
    "08-3d": "Project · 3D tab",
    "09-in-photo": "3D tab · the build placed in the photo; the arrows in the corner point the room's ways in this photo",
    "09b-in-photo-turned": "3D tab · turned and moved 6 cm off the wall; the arrows bottom-left move it right/up/out, or turn it about each (Move | Turn)",
    "10-blueprint": "Project · Blueprint tab",
    "11-build-materials": "Build tab · materials",
    "12-build-cuts": "Build tab · cut layouts",
    "13-build-steps": "Build tab · steps",
    "14-photo": "Measuring on the photo",
    "14c-photo-found": "A photo just added: the app found the A4 sheet by itself; drag a corner if it's off",
    "14b-photo-sketch": "Photo · Sketch mode: draw the build roughly; Claude follows the shape",
    "15-photo-set-scale": "Photo · set scale, with wall or floor",
    "16-settings": "Settings · Claude through Athena (your subscription) first, the API key only if Athena can't",
}

d = sys.argv[1]
note = sys.argv[2] if len(sys.argv) > 2 else ""
pngs = sorted(f for f in os.listdir(d) if f.endswith(".png"))
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
try:
    rev = subprocess.run(["git", "-C", root, "log", "-1", "--format=%h %s"], capture_output=True, text=True).stdout.strip()
    dirty = subprocess.run(["git", "-C", root, "status", "--porcelain"], capture_output=True, text=True).stdout.strip()
except Exception:
    rev, dirty = "", ""
stamp = datetime.datetime.now().strftime("%Y-%m-%d %H:%M")
state = f"{rev}{' + uncommitted changes' if dirty else ''}" if rev else ""

cards = "\n".join(
    f'<figure><a href="{html.escape(f)}"><img src="{html.escape(f)}" alt="{html.escape(CAPTIONS.get(f[:-4], f))}" loading="lazy"></a>'
    f'<figcaption>{html.escape(CAPTIONS.get(f[:-4], f[:-4]))}</figcaption></figure>'
    for f in pngs
)
page = f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Room Builder – screens</title>
<meta name="claude:search" content="A gallery of phone screenshots of the Room Builder Android app, rendered from its code with sample data. Shows the project list, photo measuring, the 3D model, blueprint, parts, cut layouts and settings, each in a phone frame with a caption.">
<style>
  :root {{ color-scheme:light dark; --ink:light-dark(#1f2a24,#e6ece8); --muted:light-dark(#5d6a62,#9fb0a6); --paper:light-dark(#f6f3ee,#14201b); --line:light-dark(#ddd6cb,#2c3b34); --forest:light-dark(#2e4a3f,#8fc2a9); --card:light-dark(#fff,#1c2a24); }}
  :root[data-theme=light] {{ color-scheme:light; }} :root[data-theme=dark] {{ color-scheme:dark; }}
  * {{ box-sizing:border-box; }}
  body {{ margin:0; font:15px/1.5 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; color:var(--ink); background:var(--paper); }}
  header {{ padding:28px 24px 8px; max-width:1400px; margin:auto; }}
  h1 {{ margin:0 0 4px; font-size:34px; line-height:1.1; color:var(--forest); }}
  .meta {{ color:var(--muted); font-size:13px; }}
  .note {{ margin-top:10px; padding:10px 14px; background:var(--card); border:1px solid var(--line); border-radius:8px; max-width:70ch; }}
  main {{ display:flex; flex-wrap:wrap; gap:28px; padding:20px 24px 48px; max-width:1400px; margin:auto; align-items:flex-start; }}
  figure {{ margin:0; width:min(300px,100%); }}
  img {{ width:100%; display:block; border-radius:18px; border:6px solid #222; background:#222; box-shadow:0 6px 20px rgba(0,0,0,.12); }}
  figcaption {{ margin-top:8px; font-size:13px; color:var(--muted); }}
</style></head><body>
<header>
  <h1>Room Builder – screens</h1>
  <div class="meta">Rendered {html.escape(stamp)} from the app's own code with sample data{(' · ' + html.escape(state)) if state else ''}. Tap a screen for full size.</div>
  {f'<div class="note">{html.escape(note)}</div>' if note else ''}
</header>
<main>
{cards}
</main></body></html>
"""
open(os.path.join(d, "index.html"), "w").write(page)
print(f"{len(pngs)} screens -> {os.path.join(d, 'index.html')}")
