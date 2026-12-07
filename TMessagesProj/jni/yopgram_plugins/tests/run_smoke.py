#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-2.0-or-later
"""Portable tests, no Gradle/NDK needed. Outputs are confined to a temporary directory.

JAVA_HOME, YG_CXX (a shell-quoted compiler command), ANDROID_JAR and YG_TEST_OUTPUT may
be supplied. With ANDROID_JAR the production Android adapter is also compiled. Without
it, two compile-only stand-ins allow the portable manager constructor to be exercised.
"""
import argparse
import contextlib
import json
import os
from pathlib import Path
import platform
import shlex
import shutil
import struct
import subprocess
import tempfile
import zipfile


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
JAVA = REPO / "src/main/java/org/telegram/messenger/plugins/yougram"
NATIVE = HERE.parent


def run(command):
    subprocess.run([str(x) for x in command], check=True)


def make_zip(path, entries, compression=zipfile.ZIP_DEFLATED):
    with zipfile.ZipFile(path, "w", compression=compression) as archive:
        for name, data in entries:
            archive.writestr(name, data)


def fixtures(output, abi, library):
    manifest = json.dumps({"id": "test.fixture", "name": "Fixture 😀", "version": "1", "api": "2.4",
                           "entry": "libfixture.so", "permissions": ["ui", "hooks", "chat.read"],
                           "settings": [{"key": "count", "type": "number", "default": 3, "min": 1, "max": 10}]}).encode()
    entries = [("manifest.json", manifest), (f"lib/{abi}/libfixture.so", library)]
    make_zip(output / "valid.ygplugin", entries)
    if (output / "libthrow.so").exists():
        make_zip(output / "throw.ygplugin", [entries[0], (entries[1][0], (output / "libthrow.so").read_bytes())])
    for name, extra in {
        "traversal": ("../escaped", b"x"), "absolute": ("/escaped", b"x"), "backslash": ("a\\b", b"x"),
        "case": ("MANIFEST.JSON", manifest), "ratio": ("bomb", b"x" * 100000),
        "conflict": ("manifest.json/x", b"x"), "manifest-size": ("manifest2.json", b"x"),
        "case-parent": (f"Lib/{abi}/other", b"x"),
    }.items():
        if name == "manifest-size":
            make_zip(output / f"bad-{name}.ygplugin", [("manifest.json", manifest + b" " * (128 * 1024)), entries[1]], zipfile.ZIP_STORED)
        else:
            make_zip(output / f"bad-{name}.ygplugin", entries + [extra])
    make_zip(output / "bad-count.ygplugin", entries + [(f"item-{i}", b"") for i in range(256)])
    make_zip(output / "bad-manifest.ygplugin", [("manifest.json", manifest.replace(b'"2.4"', b'"2.0"')), entries[1]])
    make_zip(output / "bad-elf.ygplugin", [entries[0], (entries[1][0], b"bad" * 24)])
    make_zip(output / "bad-no-manifest.ygplugin", [entries[1]])
    symlink = zipfile.ZipInfo("link")
    symlink.create_system = 3
    symlink.external_attr = 0o120777 << 16
    make_zip(output / "bad-symlink.ygplugin", entries + [(symlink, b"../../outside")])
    valid = bytearray((output / "valid.ygplugin").read_bytes())
    central = valid.index(b"PK\x01\x02")
    for name in ["encrypted", "local-name", "crc", "zip64", "overlap", "truncated"]:
        data = bytearray(valid)
        if name == "encrypted":
            struct.pack_into("<H", data, 6, struct.unpack_from("<H", data, 6)[0] | 1)
            struct.pack_into("<H", data, central + 8, struct.unpack_from("<H", data, central + 8)[0] | 1)
        elif name == "local-name": data[30] ^= 1
        elif name == "crc": data[central + 16] ^= 1
        elif name == "zip64": struct.pack_into("<I", data, central + 24, 0xffffffff)
        elif name == "overlap": struct.pack_into("<I", data, central + 42, 1)
        elif name == "truncated": data = data[:-1]
        (output / f"bad-{name}.ygplugin").write_bytes(data)
    # Common ZIP writers emit deflated directory entries and data descriptors.
    make_zip(output / "directories.ygplugin", [("lib/", b""), (f"lib/{abi}/", b"")] + entries)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work-dir", type=Path, help="Keep generated artifacts in this test output directory")
    parser.add_argument("--stage", choices=["all", "native", "java", "jni"], default="all")
    args = parser.parse_args()
    java_home = os.environ.get("JAVA_HOME")
    javac = str(Path(java_home) / "bin/javac") if java_home else shutil.which("javac")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    if not javac or not java:
        raise SystemExit("JDK 17+ is required (set JAVA_HOME)")
    cxx = shlex.split(os.environ.get("YG_CXX", shutil.which("c++") or shutil.which("g++") or ""))
    abi, machine, elf_class = {"aarch64": ("arm64-v8a", 183, 2), "arm64": ("arm64-v8a", 183, 2),
                               "x86_64": ("x86_64", 62, 2), "amd64": ("x86_64", 62, 2),
                               "armv7l": ("armeabi-v7a", 40, 1), "i686": ("x86", 3, 1)}[platform.machine().lower()]
    if args.work_dir:
        args.work_dir.mkdir(parents=True, exist_ok=True)
    output_context = contextlib.nullcontext(args.work_dir) if args.work_dir else tempfile.TemporaryDirectory(prefix="yougram-smoke-", dir=os.environ.get("YG_TEST_OUTPUT"))
    with output_context as temp:
        output = Path(temp)
        classes = output / "classes"
        classes.mkdir(exist_ok=True)
        if cxx and args.stage in ["all", "native"]:
            print("Building native fixtures, ABI smoke and JNI bridge", flush=True)
            common = cxx + ["-std=c++17", "-pthread", "-Wall", "-Wextra", "-Werror", "-fexceptions"]
            for name, define in [("fixture", None), ("old", "FIXTURE_OLD"), ("missing", "FIXTURE_NO_ENTRY"), ("throw", "FIXTURE_THROW")]:
                command = common + ["-shared", "-fPIC", "-fvisibility=hidden", "-Wno-unused-function", HERE / "fixture.cpp", "-o", output / f"lib{name}.so"]
                if define: command += [f"-D{define}"]
                run(command)
            library = (output / "libfixture.so").read_bytes()
            run(common + ["-I", NATIVE, NATIVE / "plugin_runtime.cpp", HERE / "runtime_smoke.cpp", "-ldl", "-o", output / "runtime_smoke"])
            run([output / "runtime_smoke", output / "libfixture.so", output / "libold.so", output / "libmissing.so"])
            home = Path(java_home) if java_home else Path(javac).resolve().parents[1]
            run(common + ["-shared", "-fPIC", "-I", home / "include", "-I", home / "include/linux",
                          NATIVE / "plugin_runtime.cpp", NATIVE / "yougram_jni.cpp", "-ldl", "-o", output / "libyougram_test.so"])
        elif (output / "libfixture.so").exists():
            library = (output / "libfixture.so").read_bytes()
        else:
            print("C++ compiler unavailable: running portable Java validation tests only", flush=True)
            header = bytearray(64)
            header[:7] = b"\x7fELF" + bytes([elf_class, 1, 1])
            struct.pack_into("<HHI", header, 16, 3, machine, 1)
            library = bytes(header)
        fixtures(output, abi, library)
        if args.stage == "native": return
        print("Compiling Java host and test sources", flush=True)
        android_jar = os.environ.get("ANDROID_JAR")
        sources = list(JAVA.glob("*.java"))
        support = HERE / "support"
        sources.append(support / "androidx/annotation/Keep.java")
        classpath = [classes]
        options = []
        if android_jar:
            classpath.append(Path(android_jar))
            options += ["-classpath", android_jar]
        else:
            sources.remove(JAVA / "AndroidPluginPlatform.java")
            sources += [support / "android/content/Context.java", support / "org/telegram/messenger/plugins/yougram/AndroidPluginPlatform.java"]
        run([javac, "-Xlint:all", "-Werror", "-d", classes] + options + sources + [HERE / "PluginHostTest.java"])
        command = [java, "-Xcheck:jni", "-ea", "-cp", os.pathsep.join(str(x) for x in classpath), "org.telegram.messenger.plugins.yougram.PluginHostTest"]
        if args.stage in ["all", "java"]: run(command + ["core", output, abi])
        if (cxx and args.stage == "all") or args.stage == "jni": run(command + ["jni", output, abi])


if __name__ == "__main__":
    main()
