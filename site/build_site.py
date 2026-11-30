"""Baut die GitHub-Pages-Seite: index.html + APK + version.json."""
import json, html, shutil, os, datetime

os.makedirs("_site", exist_ok=True)
shutil.copy("app/build/outputs/apk/debug/app-debug.apk", "_site/Zeiterfassung.apk")
shutil.copy("apk/version.json", "_site/version.json")
info = json.load(open("apk/version.json", encoding="utf-8"))
size_mb = os.path.getsize("_site/Zeiterfassung.apk") / 1e6
notes = "".join(
    f"<li>{html.escape(l.lstrip('- ').strip())}</li>"
    for l in info["notes"].splitlines() if l.strip()
)
today = datetime.date.today().strftime("%d.%m.%Y")

page = f"""<!DOCTYPE html>
<html lang="de"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Zeiterfassung</title>
<style>
  body{{margin:0;background:#000;color:#e6e6e6;font:16px/1.5 system-ui,-apple-system,Roboto,sans-serif}}
  main{{max-width:520px;margin:0 auto;padding:40px 20px}}
  h1{{font-size:28px;margin:0 0 4px}}
  .dim{{color:#8a8a8a;font-size:14px}}
  .card{{background:#0e0e0e;border:1px solid #1f1f1f;border-radius:16px;padding:20px;margin-top:24px}}
  a.btn{{display:block;text-align:center;background:#161616;border:1px solid #2c2c2c;border-radius:14px;
         padding:16px;color:#34c759;font-weight:600;font-size:18px;text-decoration:none;margin-top:16px}}
  a.btn:active{{background:#222}}
  ul{{padding-left:20px;margin:8px 0 0}} li{{margin:4px 0}}
  .lamps{{display:flex;gap:16px;margin-top:8px}}
  .lamp{{width:44px;height:44px;border-radius:50%;background:#0a0a0a;border:2px solid #2a2a2a}}
  .g{{box-shadow:inset 0 0 0 10px #0a0a0a,inset 0 0 0 44px #34c759}}
  .r{{box-shadow:inset 0 0 0 10px #0a0a0a,inset 0 0 0 44px #ff453a}}
</style></head><body><main>
  <div class="lamps"><div class="lamp g"></div><div class="lamp r"></div></div>
  <h1>Zeiterfassung</h1>
  <div class="dim">Version {html.escape(info["versionName"])} · {size_mb:.0f} MB · Stand {today}</div>
  <a class="btn" href="Zeiterfassung.apk">⬇ APK herunterladen</a>
  <div class="card"><b>Neu in {html.escape(info["versionName"])}</b><ul>{notes}</ul></div>
  <div class="card dim">Installieren: APK öffnen → „Installieren“ bzw. „Aktualisieren“.
    Beim ersten Mal muss der Browser Apps installieren dürfen. Deine Daten bleiben bei Updates erhalten.
    Ab Android 8.</div>
</main></body></html>"""
open("_site/index.html", "w", encoding="utf-8").write(page)
print("Seite gebaut:", info["versionName"])
