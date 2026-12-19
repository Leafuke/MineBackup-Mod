#!/usr/bin/env python3
"""Check exactly the binary being delivered, on every advertised runtime. Python 3.11+."""
import argparse
import hashlib
import json
import re
import shutil
import sys
import tempfile
import time
import tomllib
import unittest
import urllib.request
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
COMPAT = ROOT / "scripts/compat"
sys.path.insert(0, str(COMPAT))
from classfile import read_class
from runtime import Runtime
from symbols import references, errors
from check_join_notification_parity import arguments

LOCK = json.loads((COMPAT / "dependencies.json").read_text("utf8"))
WORKFLOW = ROOT / ".github/workflows/release-maintained-builds.yml"
CACHE = ROOT / "build/compat-cache"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def matrix():
    # Keep the static include list readable by Gradle/PowerShell helpers too.
    rows = []
    for block in WORKFLOW.read_text("utf8").split("\n          - id: ")[1:]:
        fields = {"id": block.splitlines()[0].strip()}
        for line in block.splitlines()[1:]:
            if not line.startswith("            "):
                break
            key, value = line.split(":", 1)
            fields[key.strip()] = value.strip().strip("'\"")
        rows.append(fields)
    require(rows and len({r["id"] for r in rows}) == len(rows), "Missing or duplicate builds")
    return rows


def props(row):
    src = ROOT / row["project_dir"] / "gradle.properties"
    return dict(re.findall(r"^(\w+)=(.*)$", src.read_text("utf8"), re.M))


def inputs(loader, mc):
    files = {"client": mc + ".jar", "api": f"{loader}-{mc}.jar"}
    if mc.startswith("1."):
        if loader == "fabric":
            files["tiny"] = mc + ".inter.jar"
        else:
            files["official"] = mc + ".mappings"
        if loader == "forge":
            files["srg"] = mc + ".mcp.zip"
    return files


def asset(row):
    versions = row["runtimes"].split()
    span = versions[0] if len(versions) == 1 else versions[0] + "-" + versions[-1]
    return f"minebackup-{row['loader']}-{span}-{props(row)['mod_version']}.jar"


def preflight(rows):
    seen = set()
    needed = set()
    versions = set()
    for row in rows:
        prop = props(row)
        compile_mc = row["minecraft"]
        loader = row["loader"]
        runs = row["runtimes"].split()
        parts = [list(map(int, mc.split("."))) for mc in runs]
        patches = [p[2] if len(p) == 3 else 0 for p in parts]
        require(runs and all(len(p) in (2, 3) and p[:2] == parts[0][:2] for p in parts)
                and patches == list(range(patches[0], patches[0] + len(runs))),
                f"Non-contiguous runtime range: {row}")
        require(row["id"] == f"{loader}-{compile_mc}" and compile_mc == prop["minecraft_version"]
                and compile_mc in runs, f"Compilation version mismatch: {row}")
        versions.add(prop["mod_version"])
        for mc in runs:
            require((loader, mc) not in seen, f"Overlapping builds: {loader} {mc}")
            seen.add((loader, mc))
            for key in inputs(loader, mc).values():
                needed.add(key)
                require(key in LOCK and re.fullmatch("[a-f0-9]{64}", LOCK[key]["sha256"]),
                        f"No pinned compatibility dependency: {key}")
        project = ROOT / row["project_dir"]
        for file in ("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "build.gradle"):
            require((project / file).is_file(), f"Missing {project / file}")
    require(len(versions) == 1, "Mixed mod versions")
    require(needed == set(LOCK), f"Runtime removed without updating the lock: {sorted(set(LOCK) - needed)}")
    require(len({asset(row) for row in rows}) == len(rows), "Duplicate release filenames")
    return len(seen)


def digest(path):
    with path.open("rb") as data:
        return hashlib.file_digest(data, "sha256").hexdigest()


def dependency(name, offline):
    path = CACHE / name
    spec = LOCK[name]
    if path.is_file() and digest(path) == spec["sha256"]:
        return path
    require(not offline, f"Missing or corrupt offline input: {path}")
    CACHE.mkdir(parents=True, exist_ok=True)
    for attempt in range(3):
        try:
            with tempfile.TemporaryDirectory(dir=CACHE) as folder:
                tmp = Path(folder) / name
                with urllib.request.urlopen(spec["url"], timeout=100) as response, tmp.open("wb") as output:
                    shutil.copyfileobj(response, output)
                require(digest(tmp) == spec["sha256"], f"Checksum mismatch: {name}")
                tmp.replace(path)
            return path
        except OSError:
            if attempt == 2:
                raise
            time.sleep(2 ** attempt)


def api_surface(jar):
    """Compare class hierarchy, access flags and JVM descriptors across loaders."""
    prefix = "com/leafuke/minebackup/api/v2/"
    result = {}
    for path in jar.namelist():
        if not path.startswith(prefix) or not path.endswith(".class"):
            continue
        info = read_class(jar.read(path))
        if not info.flags & 1:
            continue
        members = {key: flags for key, flags in info.members.items() if flags & 5}
        for signature in [*info.parents, *(desc for _, desc in members)]:
            require(not re.search(r"net/(minecraft|fabricmc|neoforged|minecraftforge)/", signature),
                    f"Platform type in {info.name}: {signature}")
        result[info.name] = (info.flags, info.parents, members)
    entry = prefix + "BackupView$Entry"
    args = f"(L{prefix}BackupReference;L{prefix}BackupDetail;ZZ"
    for suffix in (")V", "Z)V"):
        require(entry in result and result[entry][2].get(("<init>", args + suffix), 0) & 1,
                f"Missing public constructor {entry}{args}{suffix}")
    return result


def inventory(rows, folder):
    require({p.name for p in folder.glob("*.jar")} == {asset(r) for r in rows},
            "Incomplete or mismatched set of release assets")
    baseline = None
    for row in rows:
        with ZipFile(folder / asset(row)) as jar:
            metadata(jar, row)
            current = api_surface(jar)
        if baseline is None:
            baseline = current
        different = sorted(k for k in baseline.keys() | current.keys() if baseline.get(k) != current.get(k))
        require(not different, f"API v2 mismatch in {row['id']}: {different}")
    print(f"API v2: {len(baseline)} public classes, {sum(len(v[2]) for v in baseline.values())} members")


def metadata(jar, row):
    require(len(jar.namelist()) == len(jar.NameToInfo), "Duplicate entries in release JAR")
    expected_mixins = {"minebackup.mixins.json", "minebackup.client.mixins.json"}
    loader = row["loader"]
    versions = row["runtimes"].split()
    lo, hi = versions[0], versions[-1]
    patch = hi.split(".")
    after = ".".join([*patch[:-1], str(int(patch[-1]) + 1)])
    prop = props(row)
    if loader == "fabric":
        doc = json.loads(jar.read("fabric.mod.json"))
        deps = doc["depends"]
        version = doc["version"]
        require(doc["id"] == "minebackup" and doc["environment"] == "*", "Bad Fabric id or environment")
        for kind in ("main", "client", "modmenu"):
            handlers = doc["entrypoints"][kind]
            require(handlers and all(h.replace(".", "/") + ".class" in jar.NameToInfo for h in handlers),
                    f"Missing Fabric entrypoint: {kind}")
        mixins = {m if isinstance(m, str) else m["config"] for m in doc["mixins"]}
        require({"config": "minebackup.client.mixins.json", "environment": "client"} in doc["mixins"],
                "Fabric client mixins must be client-only")
        require(deps["fabricloader"] == ">=" + prop["loader_version"]
                and deps["java"] == ">=" + row["java"] and deps["fabric-api"], "Wrong Fabric dependencies")
        allowed = [lo] if lo == hi else [f">={lo} <{after}", f">={lo} <={hi}"]
        if "minecraft_range" in row:
            require(row["minecraft_range"] == f"{lo}.x" and lo.count(".") == 1, "Invalid Fabric patch range")
            allowed = [row["minecraft_range"]]
        actual = deps["minecraft"]
    else:
        doc = tomllib.loads(jar.read("META-INF/" + ("neoforge." if loader == "neoforge" else "") + "mods.toml").decode())
        mod = doc["mods"][0]
        version = mod["version"]
        if loader == "neoforge":
            mixins = {m["config"] for m in doc["mixins"]}
        else:
            manifest = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
            mixins = set(next(line.split(":", 1)[1].strip() for line in manifest.splitlines()
                              if line.startswith("MixinConfigs:")).split(","))
        deps = {d["modId"]: d["versionRange"] for d in doc["dependencies"]["minebackup"]
                if d["side"] == "BOTH" and (d.get("mandatory") is True or d.get("type") == "required")}
        expected = "[" + prop["neo_version"] + ",)" if loader == "neoforge" else "[46,48)"
        require(mod["modId"] == "minebackup" and deps[loader] == expected, "Wrong loader id or dependency")
        if "loader_version_range" in prop:
            require(doc["loaderVersion"] == prop["loader_version_range"], "Wrong FML version range")
        allowed = [f"[{lo},{after})", f"[{lo},{hi}]"]
        actual = deps["minecraft"]
    require(mixins == expected_mixins and mixins <= jar.NameToInfo.keys(), "Missing Mixin registration")
    require(doc["license"] == "MIT", "Wrong mod license")
    require(version == prop["mod_version"], f"Wrong mod version {version}")
    require(actual in allowed, f"Expected {allowed}, got {actual}")
    languages = []
    for locale in ("en_us", "zh_cn"):
        lang = f"assets/minebackup/lang/{locale}.json"
        data = json.loads(jar.read(lang))
        require(data == json.loads((ROOT / "common/src/main/resources" / lang).read_text("utf8")),
                f"Resource mismatch: {lang}")
        languages.append({key: arguments(v) for key, v in data.items()})
    require(languages[0] == languages[1], "Translation keys or parameter positions differ")
    for path in ("api/v2/MineBackupApi", "api/v2/BackupView$Entry", "dedicated/DedicatedRestoreSidecar",
                 "runtime/MineBackupRuntime", "interop/InteropClient"):
        require(f"com/leafuke/minebackup/{path}.class" in jar.NameToInfo, "Missing " + path)
    for name in jar.namelist():
        if name.endswith(".class"):
            require(int.from_bytes(jar.read(name)[6:8], "big") <= 44 + int(row["java"]), "Wrong Java level: " + name)


def check(row, offline, output):
    libs = ROOT / row["project_dir"] / "build/libs"
    jars = [p for p in libs.glob("*.jar") if not p.stem.endswith(("-dev", "-sources", "-javadoc"))]
    require(len(jars) == 1, f"{libs}: expected one release jar, found {jars}")
    source = jars[0]
    loader = row["loader"]
    checksum = digest(source)
    good = True
    with ZipFile(source) as jar:
        metadata(jar, row)
        api_surface(jar)
        invocations = []
        refs = references(jar, row["id"] == "neoforge-1.21", invocations)
        for mc in row["runtimes"].split():
            files = {kind: dependency(name, offline) for kind, name in inputs(loader, mc).items()}
            with Runtime(files, loader) as runtime:
                failures = list(errors(runtime, refs, invocations))
                if loader == "fabric" and mc == "1.21.4":
                    regression_fixture(runtime, "net/minecraft/class_3222", "method_43496",
                                       "(Lnet/minecraft/class_2561;)V")
                if loader == "neoforge" and mc == "1.21.8":
                    regression_fixture(runtime, "net/minecraft/client/player/LocalPlayer", "sendSystemMessage",
                                       "(Lnet/minecraft/network/chat/Component;)V")
            print(row["id"], mc, len(refs), "symbols", "FAILED" if failures else "OK", flush=True)
            for failure in failures:
                print("  " + failure, file=sys.stderr)
            good &= not failures
    require(good, f"Incompatible binary: {source}")
    if output:
        output.mkdir(exist_ok=True, parents=True)
        dest = output / asset(row)
        shutil.copyfile(source, dest)
        require(digest(dest) == checksum, "Artifact changed during verification")


def regression_fixture(runtime, owner, method, signature):
    require(runtime.resolve(owner), "Fixture owner missing")
    bad = {(owner, method, signature): {"4.0.2 regression"}}
    require(list(errors(runtime, bad)), f"Verifier missed {method}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--target")
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--inventory", type=Path)
    parser.add_argument("--matrix", action="store_true")
    parser.add_argument("--preflight", action="store_true")
    args = parser.parse_args()
    rows = matrix()
    count = preflight(rows)
    if args.matrix:
        print(json.dumps({"include": rows}))
        return
    print(f"Matrix: {len(rows)} builds, {count} runtimes")
    if args.preflight:
        suite = unittest.defaultTestLoader.discover(str(ROOT / "tests/compatibility"))
        require(suite.countTestCases() and unittest.TextTestRunner().run(suite).wasSuccessful(), "Verifier tests failed")
        return
    if args.inventory:
        inventory(rows, args.inventory)
        return
    if args.target:
        rows = [r for r in rows if r["id"] == args.target]
        require(rows, f"Unknown target {args.target}")
    for row in rows:
        check(row, args.offline, args.output)
    if args.output and not args.target:
        inventory(rows, args.output)


if __name__ == "__main__":
    main()
