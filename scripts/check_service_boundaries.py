"""Check shipping inputs, CI and the built APK for retired service links."""
import argparse
import hashlib
import io
import json
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
RETIRED = (
    "hidisiwa.xyz", "znjhahaha/zhengfang-apk", "znj12345/zhengfang",
    "gh-proxy.com", "ghproxy.net", "feedback_signing_secret", "map_config_client_secret",
)
TOKENS = tuple(token.encode(encoding) for token in RETIRED for encoding in ("ascii", "utf-16le"))
PROVIDER = "assets/bundled-academic/zf.eduplugin"


def check_bytes(name, data):
    normalized = data.lower()
    if any(token in normalized for token in TOKENS):
        raise ValueError(f"Retired service reference in {name}")
    if name.endswith(".eduplugin"):
        with ZipFile(io.BytesIO(data)) as package:
            for member in package.namelist():
                check_bytes(f"{name}/{member}", package.read(member))


def check_sources():
    for folder in ("app/src/main", "app/src/debug", "app/src/release", ".github", "scripts", "distribution"):
        for path in (ROOT / folder).rglob("*"):
            if "node_modules" in path.parts or "__pycache__" in path.parts or not path.is_file():
                continue
            if path.resolve() == Path(__file__).resolve() or path.suffix == ".md":
                continue
            check_bytes(str(path.relative_to(ROOT)), path.read_bytes())
    check_bytes("app/build.gradle", (ROOT / "app/build.gradle").read_bytes())


def check_apk(path):
    with ZipFile(path) as apk:
        providers = [name for name in apk.namelist() if name.endswith(".eduplugin")]
        if providers != [PROVIDER]:
            raise ValueError(f"Unexpected bundled providers: {providers}")
        entries = json.loads(apk.read("assets/bundled-academic/index.json"))["entries"]
        if len(entries) != 1 or entries[0]["id"] != "org.zf.protocol.zf" or (
            entries[0]["sha256"] != hashlib.sha256(apk.read(PROVIDER)).hexdigest()
        ):
            raise ValueError("Bundled Zhengfang package does not match its index")
        for info in apk.infolist():
            check_bytes(info.filename, apk.read(info))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    check_sources()
    if args.apk:
        check_apk(args.apk)
    print("SDUT+ service boundary checks passed.")
