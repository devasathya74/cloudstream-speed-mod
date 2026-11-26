import os
import shutil
import struct
import subprocess
import zipfile

BASE_DIR = "/data/user/0/ai.antigem/files/home/storage/REA/cloudstream_491"
TOOLS_DIR = "/data/user/0/ai.antigem/files/home/storage/REA/tools"
ORIG_APK = os.path.join(BASE_DIR, "orig_4.9.1.apk")
SMALI_7_DIR = os.path.join(BASE_DIR, "apktool_out", "smali_classes7")
JAVA_BASE = os.path.join(BASE_DIR, "java_src")
BUILD_DIR = os.path.join(BASE_DIR, "build_out")
SIGNED_DIR = os.path.join(BUILD_DIR, "signed")
FINAL_APK = "/sdcard/Download/CloudStream_4.9.1_SpeedMod.apk"

ANDROID_JAR = "/root/android-sdk/platforms/android-36/android.jar"
D8_BIN = "/root/android-sdk/build-tools/36.0.0/d8"
APKSIGNER_BIN = "/root/android-sdk/build-tools/36.0.0/apksigner"
SMALI_JAR = os.path.join(TOOLS_DIR, "smali.jar")
UBER_SIGNER_JAR = os.path.join(TOOLS_DIR, "uber-apk-signer.jar")


def run_proot(bash_script: str) -> str:
    cmd = [
        "proot-distro",
        "login",
        "ubuntu",
        "--shared-tmp",
        "-b",
        "/data/user/0/ai.antigem/files/home:/data/user/0/ai.antigem/files/home",
        "--",
        "bash",
        "-c",
        bash_script,
    ]
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.returncode != 0:
        print("STDOUT:\n", res.stdout)
        print("STDERR:\n", res.stderr)
        raise RuntimeError(f"proot command failed with code {res.returncode}")
    if res.stdout:
        print(res.stdout.strip())
    return res.stdout


def is_old_signature_entry(name: str) -> bool:
    if not name.startswith("META-INF/"):
        return False
    upper = name.upper()
    if upper == "META-INF/MANIFEST.MF":
        return True
    if "/" not in name[len("META-INF/"):]:
        return upper.endswith((".SF", ".RSA", ".DSA", ".EC"))
    return False


def zipalign(in_apk: str, out_apk: str, page_align: int = 16384) -> None:
    with open(in_apk, "rb") as fin, open(out_apk, "wb") as fout:
        fin.seek(0, os.SEEK_END)
        total_len = fin.tell()
        fin.seek(max(0, total_len - 65558))
        tail = fin.read()
        eocd_idx = tail.rfind(b"\x50\x4b\x05\x06")
        if eocd_idx < 0:
            raise RuntimeError("EOCD not found in APK")
        eocd_pos = total_len - len(tail) + eocd_idx
        fin.seek(eocd_pos)
        (
            _magic,
            _disk,
            _cd_disk,
            _cd_entries_disk,
            cd_entries_total,
            cd_size,
            cd_offset,
            _comment_len,
        ) = struct.unpack("<IHHHHIIH", fin.read(22))

        fin.seek(cd_offset)
        cd_data = fin.read(cd_size)
        cd_pos = 0
        entries = []
        fmt_cd = "<IHHHHHHIIIHHHHHII"
        for _ in range(cd_entries_total):
            (
                _c_magic,
                c_ver_made,
                c_ver_need,
                c_flags,
                c_method,
                c_time,
                c_date,
                c_crc,
                c_csize,
                c_usize,
                c_namelen,
                c_extralen,
                c_commenlen,
                c_disk,
                c_iattr,
                c_eattr,
                c_offset,
            ) = struct.unpack_from(fmt_cd, cd_data, cd_pos)
            name = cd_data[cd_pos + 46 : cd_pos + 46 + c_namelen]
            entries.append(
                {
                    "offset": c_offset,
                    "name": name,
                    "method": c_method,
                    "c_flags": c_flags,
                    "c_time": c_time,
                    "c_date": c_date,
                    "c_crc": c_crc,
                    "c_csize": c_csize,
                    "c_usize": c_usize,
                    "c_eattr": c_eattr,
                    "c_iattr": c_iattr,
                    "c_disk": c_disk,
                    "c_ver_need": c_ver_need,
                    "c_ver_made": c_ver_made,
                }
            )
            cd_pos += 46 + c_namelen + c_extralen + c_commenlen

        entries.sort(key=lambda x: x["offset"])
        new_entries = []
        fmt_lh = "<IHHHHHIIIHH"

        for ent in entries:
            fin.seek(ent["offset"])
            (
                _l_magic,
                l_ver,
                l_flags,
                l_method,
                l_time,
                l_date,
                l_crc,
                l_csize,
                l_usize,
                l_namelen,
                l_extralen,
            ) = struct.unpack(fmt_lh, fin.read(30))
            l_name = fin.read(l_namelen)
            l_extra = fin.read(l_extralen)

            cur_pos = fout.tell()
            align = 1
            if ent["method"] == 0:
                align = 4
                name_str = ent["name"].decode("latin1", errors="ignore")
                if name_str.endswith(".so"):
                    align = page_align

            hdr_len = 30 + len(l_name) + len(l_extra)
            data_offset = cur_pos + hdr_len
            padding = (align - (data_offset % align)) % align
            new_extra = l_extra + (b"\x00" * padding)

            new_lh = struct.pack(
                fmt_lh,
                0x04034B50,
                l_ver,
                l_flags,
                l_method,
                l_time,
                l_date,
                l_crc,
                l_csize,
                l_usize,
                len(l_name),
                len(new_extra),
            )
            fout.write(new_lh)
            fout.write(l_name)
            fout.write(new_extra)

            rem = ent["c_csize"]
            while rem > 0:
                chunk = fin.read(min(rem, 65536))
                if not chunk:
                    raise RuntimeError("Unexpected EOF during zipalign")
                fout.write(chunk)
                rem -= len(chunk)

            ent["new_offset"] = cur_pos
            ent["new_extra"] = new_extra
            new_entries.append(ent)

        new_cd_offset = fout.tell()
        for ent in new_entries:
            cd_hdr = struct.pack(
                fmt_cd,
                0x02014B50,
                ent["c_ver_made"],
                ent["c_ver_need"],
                ent["c_flags"],
                ent["method"],
                ent["c_time"],
                ent["c_date"],
                ent["c_crc"],
                ent["c_csize"],
                ent["c_usize"],
                len(ent["name"]),
                len(ent["new_extra"]),
                0,
                ent["c_disk"],
                ent["c_iattr"],
                ent["c_eattr"],
                ent["new_offset"],
            )
            fout.write(cd_hdr)
            fout.write(ent["name"])
            fout.write(ent["new_extra"])

        new_cd_size = fout.tell() - new_cd_offset
        new_eocd = struct.pack(
            "<IHHHHIIH",
            0x06054B50,
            0,
            0,
            len(new_entries),
            len(new_entries),
            new_cd_size,
            new_cd_offset,
            0,
        )
        fout.write(new_eocd)


def verify_zip_alignment(apk_path: str, page_align: int = 16384) -> None:
    with open(apk_path, "rb") as f:
        with zipfile.ZipFile(f, "r") as z:
            for info in z.infolist():
                if info.compress_type != 0:
                    continue
                f.seek(info.header_offset)
                sig, *_rest, namelen, extralen = struct.unpack("<IHHHHHIIIHH", f.read(30))
                assert sig == 0x04034B50
                data_offset = info.header_offset + 30 + namelen + extralen
                req = page_align if info.filename.endswith(".so") else 4
                if data_offset % req != 0:
                    raise RuntimeError(
                        f"Unaligned STORED entry {info.filename}: offset={data_offset}, req={req}"
                    )


def main() -> None:
    if os.path.exists(BUILD_DIR):
        shutil.rmtree(BUILD_DIR)
    os.makedirs(BUILD_DIR, exist_ok=True)
    os.makedirs(SIGNED_DIR, exist_ok=True)

    stub_classes = os.path.join(BUILD_DIR, "stub_classes")
    real_classes = os.path.join(BUILD_DIR, "real_classes")
    dex10_dir = os.path.join(BUILD_DIR, "dex10")
    os.makedirs(stub_classes, exist_ok=True)
    os.makedirs(real_classes, exist_ok=True)
    os.makedirs(dex10_dir, exist_ok=True)

    classes7_dex = os.path.join(BUILD_DIR, "classes7.dex")
    classes10_dex = os.path.join(dex10_dir, "classes.dex")
    helper_jar = os.path.join(BUILD_DIR, "helper.jar")

    print("=== Step 1: Compile Java helper to classes10.dex ===")
    run_proot(
        f"""
set -e
javac -source 11 -target 11 -cp '{ANDROID_JAR}' -d '{stub_classes}' $(find '{JAVA_BASE}/stubs' -name '*.java')
javac -source 11 -target 11 -cp '{ANDROID_JAR}:{stub_classes}' -d '{real_classes}' '{JAVA_BASE}/src/com/lagradost/cloudstream3/ui/player/SpeedMiniPanelHelper.java'
jar cf '{helper_jar}' -C '{real_classes}' .
'{D8_BIN}' --min-api 23 --lib '{ANDROID_JAR}' --output '{dex10_dir}' '{helper_jar}'
"""
    )

    print("=== Step 2: Assemble smali_classes7 to classes7.dex ===")
    run_proot(
        f"java -Xmx1536m -jar '{SMALI_JAR}' a -a 23 '{SMALI_7_DIR}' -o '{classes7_dex}'"
    )

    print("=== Step 3: Repackage APK preserving compression and META-INF services ===")
    unaligned_apk = os.path.join(BUILD_DIR, "unaligned.apk")
    with zipfile.ZipFile(ORIG_APK, "r") as zin, zipfile.ZipFile(unaligned_apk, "w") as zout:
        for info in zin.infolist():
            name = info.filename
            if is_old_signature_entry(name):
                continue
            if name == "classes7.dex":
                with open(classes7_dex, "rb") as f:
                    data = f.read()
                new_info = zipfile.ZipInfo(name, date_time=info.date_time)
                new_info.compress_type = zipfile.ZIP_DEFLATED
                zout.writestr(new_info, data, compress_type=zipfile.ZIP_DEFLATED)
            else:
                data = zin.read(name)
                new_info = zipfile.ZipInfo(name, date_time=info.date_time)
                new_info.compress_type = info.compress_type
                new_info.external_attr = info.external_attr
                zout.writestr(new_info, data, compress_type=info.compress_type)

        with open(classes10_dex, "rb") as f:
            c10_data = f.read()
        c10_info = zipfile.ZipInfo("classes10.dex", date_time=(1981, 1, 1, 1, 1, 0))
        c10_info.compress_type = zipfile.ZIP_DEFLATED
        zout.writestr(c10_info, c10_data, compress_type=zipfile.ZIP_DEFLATED)

    print("=== Step 4: Zipalign APK ===")
    aligned_apk = os.path.join(BUILD_DIR, "aligned.apk")
    zipalign(unaligned_apk, aligned_apk)
    verify_zip_alignment(aligned_apk)
    print("Alignment verified for all STORED entries.")

    print("=== Step 5: Sign APK with uber-apk-signer ===")
    run_proot(
        f"java -Xmx1024m -jar '{UBER_SIGNER_JAR}' --apks '{aligned_apk}' --skipZipAlign --out '{SIGNED_DIR}'"
    )

    signed_files = [f for f in os.listdir(SIGNED_DIR) if f.endswith(".apk")]
    if not signed_files:
        raise RuntimeError("No signed APK produced")
    signed_apk = os.path.join(SIGNED_DIR, signed_files[0])

    print("=== Step 6: Verify APK signature & alignment ===")
    verify_zip_alignment(signed_apk)
    run_proot(f"'{APKSIGNER_BIN}' verify --verbose '{signed_apk}'")

    shutil.copyfile(signed_apk, FINAL_APK)
    size_mb = os.path.getsize(FINAL_APK) / (1024 * 1024)
    print(f"SUCCESS: Built {FINAL_APK} ({size_mb:.2f} MB)")


if __name__ == "__main__":
    main()
