"""GitHub Actions release metadata and validation. No signing material is needed here."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

env = os.environ
apk = Path("FogHub.apk")


def run(*args):
    return subprocess.check_output(args, text=True)


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def notes():
    return env["NOTES"].replace("\\n", "\n").strip()


def prepare():
    repo = env["REPO"]
    require(re.fullmatch(r"[\w.-]+/[\w.-]+", repo, re.ASCII), "Invalid repository")
    require(re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}", env["VERSION"]), "Invalid version")
    require(0 < len(notes().encode("utf-16-le")) <= 8000, "Invalid release notes")
    require(re.fullmatch("[0-9a-fA-F]{64}", env["CERT_SHA256"]), "Set RELEASE_CERT_SHA256")
    require(run("gh", "api", f"repos/{repo}", "--jq", ".visibility").strip() == "public",
            "The downloads repository must be public")
    baseline = int(env["BASE_CODE"])
    require(baseline >= 327, "Check PREVIOUS_VERSION_CODE against the testers' APK")
    tags = run("gh", "api", "--paginate", f"repos/{repo}/releases?per_page=100",
               "--jq", ".[].tag_name").splitlines()
    codes = [int(m[1]) for tag in tags if (m := re.match(r"^v(\d+)-", tag))]
    code = max([baseline, *codes]) + 1
    require(code <= 999999999, "Version code overflow")
    with open(env["GITHUB_ENV"], "a") as out:
        print(f"CODE={code}", file=out)


def verify():
    tools = Path(env["ANDROID_HOME"]) / "build-tools/36.0.0"
    certs = run(tools / "apksigner", "verify", "--print-certs", apk)
    digests = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)", certs)
    require(digests == [env["CERT_SHA256"].lower()], "Wrong signing certificate")
    info = run(tools / "aapt2", "dump", "badging", apk)
    code, version = int(env["CODE"]), env["VERSION"]
    require(f"package: name='ru.foghub.moonlight' versionCode='{code}' versionName='{version}'" in info
            and "minSdkVersion:'21'" in info, "Unexpected APK identity, version or minSdk")
    require(0 < apk.stat().st_size <= 512 * 1024**2, "Unexpected APK size")
    manifest = dict(versionCode=code, versionName=version, notes=notes(), minSdk=21,
                    size=apk.stat().st_size, sha256=hashlib.sha256(apk.read_bytes()).hexdigest(),
                    beta=env["BETA"] == "true", mandatory=env["MANDATORY"] == "true")
    Path("update.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")


def publish():
    version = env["VERSION"]
    args = ["gh", "release", "create", f"v{env['CODE']}-{version}", "--repo", env["REPO"],
            "--title", f"FogHub Android {version}", "--notes-file", "-"]
    if env["REPO"] == env["GITHUB_REPOSITORY"]:
        args.extend(["--target", env["GITHUB_SHA"]])
    if env["BETA"] == "true":
        args.extend(["--prerelease", "--latest=false"])
    else:
        args.append("--latest")
    subprocess.run([*args, apk, "update.json"], input=notes(), text=True, check=True)


if __name__ == "__main__":
    {"prepare": prepare, "verify": verify, "publish": publish}[sys.argv[1]]()
