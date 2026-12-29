"""Publish Neon Duel to GitHub in one step.

Creates the repo if it is missing, pushes `main`, publishes (or refreshes) the release for the
current version and attaches the built APK as the release asset — which is exactly what the
in-app update checker looks for.

Auth: put a GitHub token in `.gh_token` next to this file (never commit it — it is gitignored),
or export GITHUB_TOKEN. A classic token needs `repo`; a fine-grained token needs
Repository: Administration (create repo), Contents (read/write), and Releases (read/write).

Usage: python tools/publish.py
"""
import base64
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REPO = "imanramy/NeonDuel"
API = "https://api.github.com"


def token():
    t = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    if not t:
        p = os.path.join(ROOT, ".gh_token")
        if os.path.exists(p):
            t = open(p, encoding="utf-8").read().strip()
    if not t:
        sys.exit("missing token: write it to .gh_token (gitignored) or export GITHUB_TOKEN")
    return t


def api(method, path, body=None, raw=False, content_type="application/json"):
    url = path if path.startswith("http") else API + path
    data = None
    headers = {"Authorization": "Bearer " + TOKEN, "Accept": "application/vnd.github+json",
               "User-Agent": "NeonDuel-publish", "X-GitHub-Api-Version": "2022-11-28"}
    if body is not None:
        if raw:
            data = body
            headers["Content-Type"] = content_type
        else:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            txt = r.read().decode("utf-8")
            return r.status, (json.loads(txt) if txt.strip() and not raw and txt.strip().startswith(("{", "[")) else txt)
    except urllib.error.HTTPError as e:
        txt = e.read().decode("utf-8", "replace")
        return e.code, txt


def version():
    g = open(os.path.join(ROOT, "app", "build.gradle"), encoding="utf-8").read()
    m = re.search(r"versionName\s+'([^']+)'", g)
    return m.group(1) if m else "0.0"


def run(cmd, **kw):
    print("  $", " ".join(c if "ghp_" not in c and "github_pat_" not in c else "<redacted>" for c in cmd))
    return subprocess.run(cmd, cwd=ROOT, text=True, **kw)


TOKEN = token()
VERSION = version()
TAG = "v" + VERSION
APK = os.path.join(ROOT, "build", "NeonDuel-%s.apk" % VERSION)

# 1) repo ------------------------------------------------------------------
code, body = api("GET", "/repos/%s" % REPO)
if code == 404:
    print("creating repo %s ..." % REPO)
    code, body = api("POST", "/user/repos", {
        "name": REPO.split("/")[1],
        "description": "Neon Duel — two-player Bluetooth paddle game for Android (RFCOMM, no internet needed)",
        "private": False,
        "has_issues": True,
    })
    if code not in (200, 201):
        sys.exit("could not create repo: %s %s" % (code, body))
    print("repo created:", body.get("html_url"))
elif code == 200:
    print("repo exists:", body.get("html_url"))
else:
    sys.exit("GitHub API error %s: %s" % (code, body))

# 2) push main -------------------------------------------------------------
print("pushing main ...")
auth = base64.b64encode(("x-access-token:" + TOKEN).encode()).decode()
r = run(["git", "-c", "http.sslBackend=openssl",
         "-c", "http.extraheader=AUTHORIZATION: basic " + auth,
         "push", "https://github.com/%s.git" % REPO, "main:main"],
        capture_output=True)
print(r.stdout.strip() or r.stderr.strip())
if r.returncode != 0:
    sys.exit("git push failed")

# 3) release ---------------------------------------------------------------
if not os.path.exists(APK):
    sys.exit("missing %s — build it first: gradle assembleDebug, then copy app-debug.apk" % APK)

code, rel = api("GET", "/repos/%s/releases/tags/%s" % (REPO, TAG))
if code == 404:
    print("creating release %s ..." % TAG)
    note = open(os.path.join(ROOT, "RELEASE_NOTES.md"), encoding="utf-8").read() \
        if os.path.exists(os.path.join(ROOT, "RELEASE_NOTES.md")) else "Neon Duel %s" % VERSION
    code, rel = api("POST", "/repos/%s/releases" % REPO, {
        "tag_name": TAG, "name": "Neon Duel %s" % VERSION, "body": note,
        "draft": False, "prerelease": False,
    })
    if code not in (200, 201):
        sys.exit("could not create release: %s %s" % (code, rel))
else:
    print("release %s already exists" % TAG)

# 4) upload the APK asset (replace a previous asset with the same name) ----
asset_name = "NeonDuel-%s.apk" % VERSION
existing = None
for a in (rel.get("assets") or []):
    if a.get("name") == asset_name:
        existing = a
if existing:
    api("DELETE", "/repos/%s/releases/assets/%d" % (REPO, existing["id"]))
    print("removed old asset", asset_name)

up = rel["upload_url"].split("{")[0]
print("uploading %s ..." % asset_name)
data = open(APK, "rb").read()
code, res = api("POST", up + "?name=" + asset_name, data, raw=True,
                content_type="application/vnd.android.package-archive")
if code not in (200, 201):
    sys.exit("asset upload failed: %s %s" % (code, res))
print("asset:", res.get("browser_download_url"))

print("\nDONE")
print("repo   :", "https://github.com/%s" % REPO)
print("release:", rel.get("html_url"))
print("apk    :", res.get("browser_download_url"))
