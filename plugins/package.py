import argparse
import hashlib
import json
from pathlib import Path
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

REPOSITORY = Path(__file__).resolve().parent.parent


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def installed_core_version(directory):
    package_file = (
        directory
        / "node_modules"
        / "@ble-peripheral"
        / "plugin-core"
        / "package.json"
    )
    if not package_file.is_file():
        raise SystemExit(
            "Missing @ble-peripheral/plugin-core. Run npm install in the plugin directory first."
        )
    return read_json(package_file)["version"]


def package_plugin(directory, use_repository_version):
    dist = directory / "dist"
    if not (dist / "plugin.js").is_file():
        raise SystemExit("Missing dist/plugin.js. Run npm run build first.")

    versions = read_json(REPOSITORY / "version.json")
    core_version = installed_core_version(directory)
    if versions["pluginCoreVersion"] != core_version:
        raise SystemExit(
            f"plugin-core version mismatch: version.json={versions['pluginCoreVersion']} "
            f"package.json={core_version}"
        )

    manifest = read_json(directory / "plugin.json")
    if use_repository_version:
        manifest["version"] = versions["version"]
    manifest["runtime"]["pluginCoreVersion"] = core_version

    files = {
        "plugin.json": (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode("utf-8"),
        "profile.json": (directory / "profile.json").read_bytes(),
        "README.md": (directory / "README.md").read_bytes(),
    }
    for path in dist.rglob("*"):
        if path.is_file():
            files[f"web/{path.relative_to(dist).as_posix()}"] = path.read_bytes()

    files["SHA256SUMS"] = "".join(
        f"{hashlib.sha256(contents).hexdigest()}  {name}\n"
        for name, contents in sorted(files.items())
    ).encode("utf-8")

    destination = directory / f"{directory.name}.zip"
    with tempfile.TemporaryDirectory(dir=directory) as temporary:
        staged_zip = Path(temporary) / destination.name
        with ZipFile(staged_zip, "w") as archive:
            for name, contents in sorted(files.items()):
                archive.writestr(ZipInfo(name), contents, ZIP_DEFLATED, compresslevel=9)
        staged_zip.replace(destination)
    print(f"Built {destination}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--use-repository-version", action="store_true")
    args = parser.parse_args()
    package_plugin(args.directory, args.use_repository_version)
