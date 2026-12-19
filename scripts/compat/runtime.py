"""Resolve a vanilla client (including integrated server classes) in the published namespace.

Fabric <= 1.21.11 uses intermediary, Forge uses Mojang classes + SRG members,
NeoForge uses Mojang names. 26.x ships without obfuscation. No game code is run.
"""
from __future__ import annotations

import io
import re
from contextlib import ExitStack
from zipfile import ZipFile

from classfile import ClassInfo, read_class


def descriptor(name):
    if name.endswith("[]"):
        return "[" + descriptor(name[:-2])
    return {"void": "V", "boolean": "Z", "int": "I", "byte": "B", "char": "C",
            "long": "J", "double": "D", "float": "F", "short": "S"}.get(
                name, "L" + name.replace(".", "/") + ";")


def mojang_members(lines):
    result = {}
    for line in lines:
        kind, member, _, raw = line.split()
        result_type = descriptor(kind.split(":")[-1])
        name, sep, args = member.partition("(")
        if sep:
            args = args.split(")")[0]
            result_type = "(" + "".join(descriptor(a) for a in args.split(",") if a) + ")" + result_type
        result[raw, result_type] = name
    return result


class Runtime(ExitStack):
    def __init__(self, files, loader):
        super().__init__()
        self.names = {}
        self.mapped = {}
        self.lines = {}
        self.loader = loader
        self.cache = {}
        self.game = self.enter_context(ZipFile(files["client"]))
        self.libraries = [self.enter_context(ZipFile(files["api"]))]
        if loader == "fabric":
            api = self.libraries[0]
            for path in api.namelist():
                if path.startswith("META-INF/jars/") and path.endswith(".jar"):
                    self.libraries.append(self.enter_context(ZipFile(io.BytesIO(api.read(path)))))
        if "tiny" in files:
            with ZipFile(files["tiny"]) as jar:
                lines = jar.read("mappings/mappings.tiny").decode().splitlines()
            if not lines[0].startswith("tiny\t2\t0\tofficial\tintermediary"):
                raise ValueError("unexpected Tiny namespace")
            for line in lines[1:]:
                if line.startswith("c\t"):
                    _, raw, name = line.split()
                    self.names[raw] = name
                elif line.startswith(("\tf\t", "\tm\t")):
                    _, desc, source, dest = line.split()
                    self.mapped[raw, source, desc] = dest
        if "official" in files:
            with files["official"].open(encoding="utf8") as mappings:
                for line in mappings:
                    if line.startswith("#") or not line.strip():
                        continue
                    if not line.startswith(" "):
                        name, raw = line.strip()[:-1].replace(".", "/").split(" -> ")
                        self.names[raw] = name
                        self.lines[raw] = []
                    elif loader == "neoforge":
                        self.lines[raw].append(line)
        if "srg" in files:
            with ZipFile(files["srg"]) as jar:
                lines = jar.read("config/joined.tsrg").decode().splitlines()
            for line in lines[1:]:
                if not line.startswith("\t"):
                    raw = line.split()[0]
                elif not line.startswith("\t\t"):
                    words = line.split()
                    if len(words) == 3:
                        self.mapped[raw, words[0], ""] = words[1]
                    elif len(words) == 4:
                        self.mapped[raw, words[0], words[1]] = words[2]
        self.inverse = {v: k for k, v in self.names.items()}
        self.raw = {}

    def resolve(self, name):
        if name not in self.cache:
            self.cache[name] = self.load(name)
        return self.cache[name]

    def translate(self, desc):
        return re.sub(r"L([^;]+);", lambda m: "L" + self.names.get(m[1], m[1]) + ";", desc)

    def member(self, owner, key, desc):
        raw = self.inverse.get(owner, owner)
        value = self.raw.get((raw, key, desc)) or self.mapped.get((raw, key, desc))
        if value is None and self.loader == "forge":
            value = self.mapped.get((raw, key, ""))
        return value or key

    def invoked(self, owner, method, target):
        """Check a Mixin INVOKE selector inside the target method, not just in its class."""
        raw = self.inverse.get(owner, owner)
        if raw + ".class" not in self.game.NameToInfo:
            return False
        self.resolve(owner)
        calls = {}
        read_class(self.game.read(raw + ".class"), calls)
        for (key, desc), symbols in calls.items():
            if self.member(owner, key, desc) != method[1]:
                continue
            if method[2] and method[2] != self.translate(desc):
                continue
            for c, n, d in symbols:
                t = self.names.get(c, c)
                if t != target[0] or self.translate(d) != target[2]:
                    continue
                self.resolve(t)
                if self.member(t, n, d) == target[1]:
                    return True
        return False

    def load(self, name):
        raw = self.inverse.get(name, name)
        path = raw + ".class"
        if path not in self.game.NameToInfo:
            for jar in self.libraries:
                if name + ".class" in jar.NameToInfo:
                    return read_class(jar.read(name + ".class"))
            return None
        info = read_class(self.game.read(path))
        parents = [self.names.get(p, p) for p in info.parents]
        # 1.21.x NeoForge injects these payload helpers into common listeners.
        # Resolve against the actual extension interface in the pinned universal JAR.
        if self.loader == "neoforge" and name == "net/minecraft/network/protocol/common/ClientCommonPacketListener":
            parents.append("net/neoforged/neoforge/common/extensions/ICommonPacketListener")
        mapping = mojang_members(self.lines.get(raw, ()))
        members = {}
        for (key, desc), access in info.members.items():
            mapped_desc = self.translate(desc)
            dest = mapping.get((key, mapped_desc), self.member(name, key, desc))
            # Tiny assigns the name to the first declaration, including interface methods.
            if self.loader == "fabric" and self.names and key == dest and key[0] != "<" and desc.startswith("("):
                for parent in parents:
                    self.resolve(parent)
                    inherited = self.raw.get((self.inverse.get(parent, parent), key, desc))
                    if inherited:
                        dest = inherited
                        break
            self.raw[raw, key, desc] = dest
            members[dest, mapped_desc] = access
        return ClassInfo(name, parents, members, info.references, info.annotations, info.flags)
