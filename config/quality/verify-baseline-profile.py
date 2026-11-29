#!/usr/bin/env python3
"""Check that every source ART profile rule names code in a built APK."""

from __future__ import annotations

import argparse
import hashlib
import re
import struct
import zipfile
from collections.abc import Iterable, Iterator
from itertools import chain
from pathlib import Path


def u16(data: bytes, offset: int) -> int:
    return struct.unpack_from("<H", data, offset)[0]


def u32(data: bytes, offset: int) -> int:
    return struct.unpack_from("<I", data, offset)[0]


def uleb128(data: bytes, offset: int) -> tuple[int, int]:
    value = 0
    for shift in range(0, 35, 7):
        byte = data[offset]
        offset += 1
        value |= (byte & 0x7f) << shift
        if byte < 128:
            return value, offset
    raise ValueError("Invalid DEX ULEB128 value")


def dex_definitions(data: bytes) -> tuple[set[str], set[str]]:
    if not data.startswith(b"dex\n"):
        raise ValueError("APK contains a non-DEX classes entry")
    strings = []
    for index in range(u32(data, 0x38)):
        offset = u32(data, u32(data, 0x3c) + index * 4)
        _, offset = uleb128(data, offset)
        strings.append(data[offset : data.index(b"\0", offset)].decode("utf-8", "replace"))

    types = [strings[u32(data, u32(data, 0x44) + i * 4)] for i in range(u32(data, 0x40))]
    protos = []
    for index in range(u32(data, 0x48)):
        base = u32(data, 0x4c) + index * 12
        parameters = u32(data, base + 8)
        arguments = ""
        if parameters:
            arguments = "".join(
                types[u16(data, parameters + 4 + i * 2)] for i in range(u32(data, parameters))
            )
        protos.append(f"({arguments}){types[u32(data, base + 4)]}")

    method_ids = []
    for index in range(u32(data, 0x58)):
        base = u32(data, 0x5c) + index * 8
        method_ids.append(
            f"{types[u16(data, base)]}->{strings[u32(data, base + 4)]}{protos[u16(data, base + 2)]}"
        )

    classes: set[str] = set()
    methods: set[str] = set()
    for index in range(u32(data, 0x60)):
        base = u32(data, 0x64) + index * 32
        owner = types[u32(data, base)]
        classes.add(owner)
        offset = u32(data, base + 24)
        if not offset:
            continue
        static_fields, offset = uleb128(data, offset)
        instance_fields, offset = uleb128(data, offset)
        direct_methods, offset = uleb128(data, offset)
        virtual_methods, offset = uleb128(data, offset)
        for _ in range(static_fields + instance_fields):
            _, offset = uleb128(data, offset)
            _, offset = uleb128(data, offset)
        for count in (direct_methods, virtual_methods):
            method_index = 0
            for _ in range(count):
                delta, offset = uleb128(data, offset)
                method_index += delta
                _, offset = uleb128(data, offset)  # access flags
                _, offset = uleb128(data, offset)  # code offset
                method = method_ids[method_index]
                if not method.startswith(owner + "->"):
                    raise ValueError(f"DEX method belongs to another class: {method}")
                methods.add(method)
    return classes, methods


ART_TYPE = r"\[*(?:[ZBSCIFJD]|L[A-Za-z0-9_/$-]+;)"
FAMILY = re.compile(
    rf"(H?S?P?)(L[A-Za-z0-9_/$-]+[/$])\*;(?:->((?:[A-Za-z0-9_$-]+|<init>|<clinit>)"
    rf"\((?:{ART_TYPE})*\)(?:V|{ART_TYPE})))?"
)
FAMILY_SUFFIX = re.compile(r"[-A-Za-z0-9_$<>\[\]]*")
FamilyGroups = dict[str, dict[str, str]]  # signature -> owner prefix -> source selector
Rule = tuple[str, str, int]  # owner, optional signature, mask


def in_family(prefix: str, owner: str) -> bool:
    return owner.startswith(prefix) and FAMILY_SUFFIX.fullmatch(owner[len(prefix):]) is not None


def family_selectors(lines: list[str]) -> tuple[FamilyGroups, set[str], tuple[str, ...] | None]:
    """Only direct package members or nested classes, with an optional exact signature."""
    groups = {}
    selectors = set()
    for line in lines:
        match = FAMILY.fullmatch(line)
        if not match or bool(match[1]) != bool(match[3]) or "$$ExternalSynthetic" in line:
            continue  # Leave every other wildcard for the original verifier to reject or check.
        siblings = groups.setdefault(match[3] or "", {})
        if any(in_family(prefix, match[2]) or in_family(match[2], prefix) for prefix in siblings):
            raise ValueError(f"Overlapping family selectors: {line}")
        siblings[match[2]] = line
        selectors.add(line)
    headers = [line for line in lines if line.startswith("# family-coverage")]
    if not headers and not selectors:
        return groups, selectors, None
    header = re.fullmatch(r"# family-coverage-v1 beta=([0-9a-f]{64}) dex=([0-9a-f]{64})", headers[0]) if len(headers) == 1 else None
    if not header or not selectors:
        raise ValueError("Family selectors require exactly one valid family coverage header")
    return groups, selectors, header.groups()


def selected_family(groups: FamilyGroups, owner: str, signature: str) -> str | None:
    name = owner[:-1]
    return next((selector for prefix, selector in groups.get(signature, {}).items() if in_family(prefix, name)), None)


def expanded_rules(expanded: Path) -> Iterator[Rule]:
    for line in expanded.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        match = re.fullmatch(r"(H?S?P?)(L[^;\s*?]+;)(->[^\s*?]+\([^\s*?]*\)[^\s*?]+)?", line)
        if not match or bool(match[1]) != bool(match[3]):
            raise ValueError(f"Malformed expanded rule: {line}")
        mask = sum(value for flag, value in (("H", 1), ("S", 2), ("P", 4)) if flag in match[1]) if match[3] else 2
        yield match[2], match[3][2:] if match[3] else "", mask


def check_family_pin(
    groups: FamilyGroups, selectors: set[str], rules: Iterable[Rule], expected: str, variant: str, literals: set[str],
) -> None:
    members = {}
    for owner, signature, mask in rules:
        selector = selected_family(groups, owner, signature)
        if selector is None:
            continue
        target = f"{owner}->{signature}" if signature else owner
        if target in literals or "$$ExternalSynthetic" in target:
            raise ValueError(f"Family selector overlaps a literal or synthetic target: {target}")
        key = selector, target
        members[key] = members.get(key, 0) | mask
    if {selector for selector, _ in members} != selectors:
        raise ValueError(f"Family selector has no {variant} targets")
    # The Profile DEX pin uses raw definitions, not flags from the source rule.
    rows = (f"{selector}\t{target}" + (f"\t{members[selector, target]}" if variant == "Beta" else "")
            for selector, target in sorted(members))
    if hashlib.sha256("".join(row + "\n" for row in rows).encode("utf-8")).hexdigest() != expected:
        raise ValueError(f"Family {variant} coverage changed; review a literal control before updating the header")


def wildcard_owners(lines: list[str], expanded: Path | None, families: FamilyGroups) -> dict[str, str]:
    """Check compact selectors against reviewed effective AGP coverage."""
    selectors = {}
    patterns = {}
    headers = [line for line in lines if line.startswith("# wildcard-coverage")]
    for line in lines:
        if line.startswith("#") or not any(char in line for char in "*?"):
            continue
        match = re.fullmatch(
            r"(H?S?P?)(L[A-Za-z0-9_/$]+;)->(\*\*|[A-Za-z0-9_$-]+\*?|<init>|<clinit>)\(\*\*\)\*\*",
            line,
        )
        if not match or not match[1]:
            raise ValueError(f"Unsupported wildcard rule: {line}")
        owner, name = match[2], match[3]
        siblings = patterns.setdefault(owner, {})
        if name in siblings:
            raise ValueError(f"Duplicate wildcard selector: {owner}->{name}")
        for other in siblings:
            if (
                name == "**" or other == "**"
                or name.endswith("*") and other.startswith(name[:-1])
                or other.endswith("*") and name.startswith(other[:-1])
            ):
                raise ValueError(f"Overlapping wildcard selectors: {owner}")
        # AGP uses ASCII wildcards for names and prototypes; check complete exact-output witnesses.
        if name == "**":
            expression = r"[-A-Za-z0-9_$<>/;\[\]]*"
        elif name.endswith("*"):
            expression = re.escape(name[:-1]) + r"[-A-Za-z0-9_$<>\[\]]*"
        else:
            expression = re.escape(name)
        expression += r"\([-A-Za-z0-9_$<>/;\[\]]*\)[-A-Za-z0-9_$<>/;\[\]]*"
        siblings[name] = (line, re.compile(expression))
        selectors[line] = owner
    if not selectors:
        if headers:
            raise ValueError("Wildcard coverage header without selectors")
        return selectors
    if len(headers) != 1:
        raise ValueError("Exactly one wildcard coverage header is required")
    expected = re.fullmatch(
        r"# wildcard-coverage-v1 classes=(0|[1-9][0-9]*) methods=(0|[1-9][0-9]*) sha256=([0-9a-f]{64})",
        headers[0],
    )
    if not expected:
        raise ValueError("Malformed wildcard coverage header")
    if expanded is None:
        raise ValueError("Wildcard rules require --expanded-profile from AGP")
    owners = set(patterns)
    rules = {}
    covered = set()
    for owner, signature, mask in expanded_rules(expanded):
        if owner not in owners:
            continue
        if signature:
            for selector, expression in patterns[owner].values():
                if expression.fullmatch(signature):
                    if selected_family(families, owner, signature):
                        raise ValueError(f"Family selector overlaps an exact-owner wildcard: {owner}->{signature}")
                    covered.add(selector)
        key = f"M\t{owner}->{signature}" if signature else f"C\t{owner}"
        rules[key] = rules.get(key, 0) | mask
    if covered != set(selectors):
        raise ValueError("Wildcard selector has no expanded methods")
    canonical = "".join(f"{key}\t{rules[key]}\n" for key in sorted(rules, key=lambda key: key.encode("utf-8")))
    counts = (sum(key.startswith("C\t") for key in rules), sum(key.startswith("M\t") for key in rules))
    actual = (*counts, hashlib.sha256(canonical.encode("utf-8")).hexdigest())
    if actual != (int(expected[1]), int(expected[2]), expected[3]):
        raise ValueError("Wildcard coverage changed; review a literal control before updating the header")
    return selectors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, action="append", default=[], help="APK to inspect; repeat for each variant")
    parser.add_argument("--profile-apk", type=Path, help="Unminified Profile APK used for raw family membership")
    parser.add_argument("--profile", type=Path, required=True, help="source baseline-prof.txt")
    parser.add_argument("--expanded-profile", type=Path, help="AGP's exact pre-R8 wildcard expansion")
    parser.add_argument("--pruned-output", type=Path, help="write live rules to a new file")
    args = parser.parse_args()
    lines = args.profile.read_text(encoding="utf-8").splitlines()
    apks = [args.profile_apk, *args.apk] if args.profile_apk else args.apk
    if not apks:
        parser.error("at least one --apk or --profile-apk is required")
    families, family_lines, pins = family_selectors(lines)
    selectors = wildcard_owners([line for line in lines if line not in family_lines], args.expanded_profile, families)
    if pins:
        if args.expanded_profile is None or args.profile_apk is None:
            raise ValueError("Family selectors require --expanded-profile and --profile-apk")
        literals = {re.sub(r"^[HSP]+", "", line) for line in lines if not line.startswith("#") and "*" not in line and "?" not in line}
        check_family_pin(families, family_lines, expanded_rules(args.expanded_profile), pins[0], "Beta", literals)

    classes: set[str] = set()
    methods: set[str] = set()
    for apk_path in apks:
        apk_classes, apk_methods = set(), set()
        with zipfile.ZipFile(apk_path) as apk:
            dex_names = sorted(name for name in apk.namelist() if re.fullmatch(r"classes\d*\.dex", name))
            if not dex_names:
                raise ValueError(f"No DEX files in {apk_path}")
            for name in dex_names:
                dex_classes, dex_methods = dex_definitions(apk.read(name))
                apk_classes.update(dex_classes)
                apk_methods.update(dex_methods)
        if pins and apk_path == args.profile_apk:
            rules = ((target, "", 0) for target in apk_classes)
            methods_with_owner = ((owner, signature, 0) for owner, signature in (target.split("->", 1) for target in apk_methods))
            check_family_pin(families, family_lines, chain(rules, methods_with_owner), pins[1], "Profile DEX", literals)
        classes.update(apk_classes)
        methods.update(apk_methods)

    live = []
    stale = []
    for line in lines:
        if not line or line.startswith("#") or line in family_lines:
            live.append(line)
            continue
        if line in selectors:
            if selectors[line] not in classes:
                raise ValueError(f"Wildcard owner missing from APKs: {selectors[line]}")
            live.append(line)
            continue
        descriptor = re.sub(r"^[HSP]+", "", line)
        if descriptor in (methods if "->" in descriptor else classes):
            live.append(line)
        else:
            stale.append(line)

    print(f"Baseline profile: {len(live)} live, {len(stale)} stale rules")
    if args.pruned_output:
        if args.pruned_output.exists():
            parser.error(f"refusing to overwrite {args.pruned_output}")
        args.pruned_output.write_text("\n".join(live) + "\n", encoding="utf-8")
        print(f"Wrote {args.pruned_output}")
        return 0
    for rule in stale[:10]:
        print(f"Stale: {rule}")
    return 1 if stale else 0


if __name__ == "__main__":
    raise SystemExit(main())
