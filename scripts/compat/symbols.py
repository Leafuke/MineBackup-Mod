"""Static linkage checks for the actual mod jar, after remap/reobfuscation."""
import json
import re

from classfile import classes, lookup

PREFIXES = ("net/minecraft/", "net/fabricmc/fabric/", "net/neoforged/neoforge/",
            "net/minecraftforge/network/", "net/minecraftforge/common/",
            "net/minecraftforge/event/", "net/minecraftforge/client/")
FUTURE = "Ljava/util/concurrent/CompletableFuture;"


def selector(default_owner, text):
    owner = default_owner
    if text.startswith("L") and ";" in text:
        owner, text = text[1:].split(";", 1)
    if "(" in text:
        key, params = text.split("(", 1)
        return owner, key, "(" + params
    key, _, desc = text.partition(":")
    return owner, key, desc


def mixin_refs(info, mapping, invocations=None):
    names = []
    for _, kind, args in info.annotations:
        if kind.endswith("/Mixin;"):
            names.extend(v[1:-1] for v in args.get("value", []))
            names.extend(v.replace(".", "/") for v in args.get("targets", []))
    for owner in names:
        yield owner, "", ""
        for method, kind, args in info.annotations:
            typ = kind.split("/")[-1].rstrip(";")
            if typ == "Shadow":
                for name, desc in info.members:
                    if name == method:
                        yield owner, name, desc
            if typ in ("Accessor", "Invoker"):
                value = args["value"]
                target, key, desc = selector(owner, mapping.get(value, value))
                if not desc:
                    desc = next(d for name, d in info.members if name == method)
                    if typ == "Accessor":
                        desc = desc.split(")")[1]
                yield target, key, desc
            for name in args.get("method", []):
                yield selector(owner, mapping.get(name, name))
            at = args.get("at", [])
            for _, injection in at if isinstance(at, list) else [at]:
                text = injection.get("target")
                if text:
                    target = selector(owner, mapping.get(text, text))
                    yield target
                    if invocations is not None and injection.get("value") == "INVOKE":
                        for name in args.get("method", []):
                            method = selector(owner, mapping.get(name, name))
                            invocations.append((info.name, method, target))


def references(jar, synchronous_neo=False, invocations=None):
    refmap = {}
    if "minebackup.refmap.json" in jar.NameToInfo:
        refmap = json.loads(jar.read("minebackup.refmap.json"))["mappings"]
    active = set()
    for config in ("minebackup.mixins.json", "minebackup.client.mixins.json"):
        cfg = json.loads(jar.read(config))
        for side in ("mixins", "client", "server"):
            for name in cfg.get(side, []):
                cls = (cfg["package"] + "." + name).replace(".", "/")
                if cls + ".class" not in jar.NameToInfo:
                    raise ValueError("missing configured mixin " + cls)
                if synchronous_neo and name == "SavedDataStorageAccessor" and cfg.get("plugin", "").endswith(".SaveMixinPlugin"):
                    continue
                active.add(cls)
    refs = {}
    for info in classes(jar):
        symbols = set(info.references)
        if info.name in active:
            symbols.update(mixin_refs(info, refmap.get(info.name, {}), invocations))
        for symbol in symbols:
            if symbol[0].startswith(PREFIXES):
                refs.setdefault(symbol, set()).add(info.name.rsplit("/", 1)[-1])
    return refs


def errors(runtime, refs, invocations=()):
    for caller, method, target in invocations:
        if not runtime.invoked(method[0], method, target):
            yield f"{caller}: missing invocation {target} inside {method}"
    for symbol, callers in sorted(refs.items()):
        if not lookup(runtime.resolve, *symbol):
            owner, name, desc = symbol
            yield f"{', '.join(sorted(callers))} -> {owner}.{name}{desc}"
