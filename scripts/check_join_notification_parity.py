#!/usr/bin/env python3
"""Check join-notification preferences and translations for each maintained target."""

import json
from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parents[1]
BASELINE = ROOT / "common"
PACKAGE = Path("src/main/java/com/leafuke/minebackup")
LANG = Path("src/main/resources/assets/minebackup/lang")
KEY = "automation.joinStatusNotification.mode"
PREFIX = "minebackup.message.auto.welcome."


def source_path(project, relative):
    local = project / relative
    if project != BASELINE and local.exists():
        raise ValueError(f"unexpected duplicate of shared source: {local}")
    return BASELINE / relative


def config_contract(project):
    source = source_path(project, PACKAGE / "config/Config.java").read_text(encoding="utf-8")
    enum = re.search(r"public enum JoinStatusNotificationMode \{(.*?)\n    \}", source, re.S)
    default = re.search(
        r"JOIN_STATUS_NOTIFICATION_MODE_DEFAULT\s*=\s*JoinStatusNotificationMode\.(\w+)",
        source,
    )
    if not enum or not default:
        raise ValueError("missing join notification enum or default")
    if source.count('"' + KEY + '"') != 2:
        raise ValueError("join notification key must be read and written")
    return default.group(1), re.sub(r"\s+", "", enum.group(1))


def language_contract(project, locale):
    data = json.loads(source_path(project, LANG / (locale + ".json")).read_text(encoding="utf-8"))
    return {key: value for key, value in data.items() if key.startswith(PREFIX)}


def arguments(text):
    """Minecraft supports both sequential %s and numbered %n$s arguments."""
    result = []
    sequential = 0
    for match in re.finditer(r"%(?:%|(?:(\d+)\$)?s)", text):
        if match[0] == "%%":
            continue
        if match[1]:
            result.append(int(match[1]))
        else:
            sequential += 1
            result.append(sequential)
    return sorted(result)


def main():
    workflow = (ROOT / ".github/workflows/release-maintained-builds.yml").read_text(encoding="utf-8")
    projects = re.findall(r"^\s+project_dir:\s*['\"]?([^'\"\s]+)['\"]?\s*$", workflow, re.M)
    if not projects or len(projects) != len(set(projects)):
        raise ValueError("missing or duplicated maintained project directories")
    if "Fabric/Fabric-26.1" not in projects:
        raise ValueError("baseline is absent from the maintained matrix")
    expected_config = config_contract(BASELINE)
    if expected_config[0] != "ALWAYS":
        raise ValueError("baseline default must remain ALWAYS")
    errors = []
    for relative in projects:
        project = ROOT / relative
        try:
            if "gradle/shared-sources.gradle" not in (project / "build.gradle").read_text(encoding="utf-8"):
                raise ValueError("missing shared source sets")
            if config_contract(project) != expected_config:
                raise ValueError("notification enum/parser or default differs from baseline")
            en = language_contract(project, "en_us")
            zh = language_contract(project, "zh_cn")
            required = {PREFIX + mode for mode in ("enabled", "disabled", "remind")}
            if not required.issubset(en) or en.keys() != zh.keys():
                raise ValueError("missing or mismatched welcome translation keys")
            for key in en:
                if arguments(en[key]) != arguments(zh[key]):
                    raise ValueError(f"{key}: translation arguments differ")
            print(relative + ": OK")
        except (OSError, ValueError) as error:
            errors.append(relative + ": " + str(error))
    for error in errors:
        print(error, file=sys.stderr)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
