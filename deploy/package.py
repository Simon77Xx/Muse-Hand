"""Reproducible file allow-list. Never archive SDK caches, phone state or the GUI project."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
from shutil import copyfile
import hashlib

root = Path(__file__).resolve().parents[1]
dist = root / "dist"
dist.mkdir(exist_ok=True)
linux = [
    "LINUX.md", "docs/protocol.md", "docs/safety.md",
    "relay-server/requirements.txt", "relay-server/protocol.py", "relay-server/relay.py",
    "relay-server/test_relay.py", "muse-skill/SKILL.md", "muse-skill/phone.py", "muse-skill/skill.yaml",
    "deploy/install-skill.sh",
    "deploy/selfcheck.sh", "deploy/start.sh", "deploy/check_cli.py", "deploy/bootstrap.sh",
    "deploy/Caddyfile", "deploy/muse-hand.service",
]
bundle = dist / "muse-hand-linux.zip"
wheels = sorted((root / ".build/linux-wheels").glob("*.whl"))
for abi in ("cp312", "cp314"):
    for name in ("aiohttp", "frozenlist", "multidict", "propcache", "yarl"):
        if not any(p.name.startswith(name + "-") and "-" + abi + "-" in p.name for p in wheels):
            raise SystemExit(f"Missing {name} {abi}: run python deploy/fetch_wheels.py first")
with ZipFile(bundle, "w", ZIP_DEFLATED) as z:
    for wheel in wheels:
        z.write(wheel, "muse-hand/wheels/" + wheel.name)
    for rel in linux:
        z.writestr("muse-hand/" + rel, (root / rel).read_bytes().replace(b"\r\n", b"\n"))
with ZipFile(bundle) as z:
    assert z.testzip() is None and len(z.namelist()) == len(linux) + len(wheels)
artifacts = [bundle]
for module in ("app", "practice"):
    name = module + "-debug.apk"
    copyfile(root / "android-executor" / module / "build/outputs/apk/debug" / name, dist / name)
    artifacts.append(dist / name)
checksums = "\n".join(hashlib.sha256(p.read_bytes()).hexdigest() + "  " + p.name for p in artifacts)
(dist / "SHA256SUMS.txt").write_text(checksums + "\n", encoding="ascii")
print(checksums)
