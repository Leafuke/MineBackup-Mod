"""Read the JVM symbols used by a release jar, including lambda bootstrap arguments."""
from __future__ import annotations

import io
import re
import struct
from dataclasses import dataclass
from zipfile import ZipFile


@dataclass
class ClassInfo:
    name: str
    parents: list[str]
    members: dict[tuple[str, str], int]
    references: set[tuple[str, str, str]]
    annotations: list[tuple[str, str, dict]]
    flags: int


def invoked_indices(code):
    """Walk instructions, including switch alignment and wide operands (JVMS 6.5)."""
    pc = 0
    while pc < len(code):
        op = code[pc]
        if 0xb6 <= op <= 0xb9:
            yield struct.unpack_from(">H", code, pc + 1)[0]
        if op in (0xaa, 0xab):  # tableswitch / lookupswitch
            aligned = (pc + 4) & ~3
            if op == 0xaa:
                low, high = struct.unpack_from(">ii", code, aligned + 4)
                pc = aligned + 12 + (high - low + 1) * 4
            else:
                pairs = struct.unpack_from(">i", code, aligned + 4)[0]
                pc = aligned + 8 + pairs * 8
        elif op == 0xc4:
            pc += 6 if code[pc + 1] == 0x84 else 4
        elif op in (0xb9, 0xba, 0xc8, 0xc9):
            pc += 5
        elif op == 0xc5:
            pc += 4
        elif (op in (0x11, 0x13, 0x14, 0x84, 0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7)
              or 0x99 <= op <= 0xa8 or 0xb2 <= op <= 0xb8):
            pc += 3
        elif op in (0x10, 0x12, 0xa9, 0xbc) or 0x15 <= op <= 0x19 or 0x36 <= op <= 0x3a:
            pc += 2
        else:
            pc += 1


def read_class(data: bytes, calls=None) -> ClassInfo:
    stream = io.BytesIO(data)
    read = stream.read
    if read(4) != b"\xca\xfe\xba\xbe":
        raise ValueError("invalid class file")
    read(4)

    def u2():
        return struct.unpack(">H", read(2))[0]

    def u1():
        return read(1)[0]

    cp = [None] * u2()
    index = 1
    while index < len(cp):
        tag = u1()
        if tag == 1:
            cp[index] = read(u2()).decode("utf8", errors="replace")
        elif tag in (3, 4, 17, 18):
            read(4)
        elif tag in (5, 6):
            read(8)
            index += 1
        elif tag in (7, 8, 16, 19, 20):
            cp[index] = (tag, u2())
        elif tag in (9, 10, 11, 12):
            cp[index] = (tag, u2(), u2())
        elif tag == 15:
            cp[index] = (tag, u1(), u2())
        else:
            raise ValueError(f"unknown constant tag {tag}")
        index += 1

    def cls(i):
        return cp[cp[i][1]] if i else ""

    def annotation():
        kind = cp[u2()]
        return kind, {cp[u2()]: value() for _ in range(u2())}

    def value():
        tag = chr(u1())
        if tag == "[":
            return [value() for _ in range(u2())]
        if tag == "@":
            return annotation()
        if tag == "e":
            u2()
        return cp[u2()]

    annotations = []

    def reference(item):
        _, owner, pair = item
        return cls(owner), cp[cp[pair][1]], cp[cp[pair][2]]

    def attributes(member, signature=None):
        for _ in range(u2()):
            key = cp[u2()]
            size = struct.unpack(">I", read(4))[0]
            if key == "Code" and calls is not None:
                end = stream.tell() + size
                read(4)
                code = read(struct.unpack(">I", read(4))[0])
                calls[member, signature] = {reference(cp[i]) for i in invoked_indices(code)}
                stream.seek(end)
            elif key in ("RuntimeVisibleAnnotations", "RuntimeInvisibleAnnotations"):
                for _ in range(u2()):
                    kind, args = annotation()
                    annotations.append((member, kind, args))
            else:
                stream.seek(size, 1)

    flags, name, parent = u2(), cls(u2()), cls(u2())
    parents = ([parent] if parent else []) + [cls(u2()) for _ in range(u2())]
    members = {}
    for _ in range(2):  # fields, then methods
        for _ in range(u2()):
            access, key, desc = u2(), cp[u2()], cp[u2()]
            members[key, desc] = access
            attributes(key, desc)
    attributes("")

    # A MethodHandle points to a member constant even if no invoke instruction
    # in this class directly calls it. Inspect all such constants, not just code.
    refs = set()
    for item in cp:
        if not isinstance(item, tuple):
            continue
        if item[0] in (9, 10, 11):
            refs.add(reference(item))
        elif item[0] == 7:
            refs.add((cp[item[1]], "", ""))
        elif item[0] in (12, 16):
            desc = cp[item[-1]]
            refs.update((c, "", "") for c in re.findall("L([^;]+);", desc))
    for _, desc in members:
        refs.update((c, "", "") for c in re.findall("L([^;]+);", desc))
    return ClassInfo(name, parents, members, refs, annotations, flags)


def classes(jar: ZipFile):
    for name in jar.namelist():
        if name.endswith(".class") and not name.startswith("META-INF/"):
            yield read_class(jar.read(name))


def lookup(index, owner, name, desc, seen=None):
    if seen is None:
        seen = set()
    if owner in seen:
        return False
    seen.add(owner)
    info = index(owner)
    if info is None:
        return False
    if not name or (name, desc) in info.members:
        return True
    if not desc and any(n == name for n, _ in info.members):
        return True
    if name == "<init>":
        return False
    return any(lookup(index, parent, name, desc, seen) for parent in info.parents)
