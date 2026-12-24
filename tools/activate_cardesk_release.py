#!/usr/bin/env python3
"""在 NAS 宿主机上激活 CarDesk 更新归档。

用法：
  python3 activate_cardesk_release.py \
      --root /vol1/1000/car-nas-workbench/releases/cardesk \
      --channel stable \
      --staging /vol1/1000/car-nas-workbench/releases/cardesk/stable/.staging/<txn>

流程与 car-nas-workbench 的 activate_android_release.py 一致：
1. 校验暂存 update.json 与 APK 大小 / SHA-256；
2. 归档到 versions/<versionCode>/（不可变，同版本同摘要幂等，同版本不同摘要拒绝）；
3. 追加 history.json；
4. 原子替换 <channel>/update.json。
"""

import argparse
import datetime
import fcntl
import hashlib
import json
import os
import re
import shutil
import stat
import sys
import tempfile

CHANNEL_RE = re.compile(r"^(stable|preview)$")
VERSION_CODE_RE = re.compile(r"^[1-9][0-9]{0,9}$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
APK_NAME_RE = re.compile(r"^CarDesk-[A-Za-z0-9._-]+\.apk$")
MAX_MANIFEST_BYTES = 32 * 1024


def fail(msg, code=1):
    print("ACTIVATE FAILED: " + msg, flush=True)
    sys.exit(code)


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def is_regular_file(path):
    try:
        st = os.lstat(path)
    except OSError:
        return False
    return stat.S_ISREG(st.st_mode) and not stat.S_ISLNK(st.st_mode)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", required=True)
    ap.add_argument("--channel", required=True)
    ap.add_argument("--staging", required=True)
    args = ap.parse_args()

    if not CHANNEL_RE.match(args.channel):
        fail("channel invalid")
    root = os.path.abspath(args.root)
    staging = os.path.abspath(args.staging)
    channel_dir = os.path.join(root, args.channel)
    if not staging.startswith(root + os.sep):
        fail("staging outside root")
    if not os.path.isdir(staging):
        fail("staging not found")

    manifest_path = os.path.join(staging, "update.json")
    if not is_regular_file(manifest_path):
        fail("staged update.json missing")
    raw = open(manifest_path, "rb").read()
    if not raw or len(raw) > MAX_MANIFEST_BYTES or raw.startswith(b"\xef\xbb\xbf"):
        fail("manifest size/encoding invalid")
    try:
        manifest = json.loads(raw.decode("utf-8"))
    except Exception:
        fail("manifest json invalid")
    if not isinstance(manifest, dict):
        fail("manifest must be object")

    version = str(manifest.get("version") or "").strip()
    version_code = manifest.get("versionCode")
    if not version:
        fail("version missing")
    if not isinstance(version_code, int) or isinstance(version_code, bool) or not VERSION_CODE_RE.match(str(version_code)):
        fail("versionCode invalid")
    if manifest.get("channel") not in (None, args.channel):
        fail("channel mismatch")
    apk = manifest.get("apk")
    if not isinstance(apk, dict):
        fail("apk section missing")
    apk_name = str(apk.get("name") or "").strip()
    if not APK_NAME_RE.match(apk_name):
        fail("apk name invalid")
    expected_url = "cardesk/%s/versions/%d/%s" % (args.channel, version_code, apk_name)
    if str(apk.get("url") or "").strip() != expected_url:
        fail("apk url invalid")
    size = apk.get("size")
    sha = str(apk.get("sha256") or "").strip().lower()
    if not isinstance(size, int) or isinstance(size, bool) or size <= 0 or size > 128 * 1024 * 1024:
        fail("apk size invalid")
    if not SHA256_RE.match(sha):
        fail("apk sha256 invalid")

    staged_apk = os.path.join(staging, apk_name)
    if not is_regular_file(staged_apk):
        fail("staged apk missing")
    if os.path.getsize(staged_apk) != size:
        fail("staged apk size mismatch")
    if sha256_file(staged_apk) != sha:
        fail("staged apk sha256 mismatch")

    os.makedirs(channel_dir, exist_ok=True)
    lock_path = os.path.join(channel_dir, ".publish.lock")
    lock_fd = os.open(lock_path, os.O_CREAT | os.O_RDWR, 0o644)
    try:
        fcntl.flock(lock_fd, fcntl.LOCK_EX)

        versions_dir = os.path.join(channel_dir, "versions", str(version_code))
        target_apk = os.path.join(versions_dir, apk_name)
        os.makedirs(versions_dir, exist_ok=True)
        if is_regular_file(target_apk):
            existing_sha = sha256_file(target_apk)
            if existing_sha != sha:
                fail("version already archived with different sha256")
        else:
            tmp_target = target_apk + ".tmp." + str(os.getpid())
            shutil.copyfile(staged_apk, tmp_target)
            os.replace(tmp_target, target_apk)
        if sha256_file(target_apk) != sha:
            fail("archived apk verification failed")

        with open(os.path.join(versions_dir, "update.json"), "wb") as f:
            f.write(raw)
        with open(os.path.join(versions_dir, "SHA256SUMS"), "w", encoding="utf-8", newline="\n") as f:
            f.write("%s  %s\n" % (sha, apk_name))

        # history.json
        history_path = os.path.join(channel_dir, "history.json")
        history = {"schemaVersion": 1, "entries": []}
        if is_regular_file(history_path):
            try:
                old = json.loads(open(history_path, "r", encoding="utf-8").read())
                if isinstance(old, dict) and isinstance(old.get("entries"), list):
                    history = old
            except Exception:
                fail("history.json unreadable")
        current_path = os.path.join(channel_dir, "update.json")
        previous_code = None
        if is_regular_file(current_path):
            try:
                cur = json.loads(open(current_path, "r", encoding="utf-8").read())
                if isinstance(cur, dict) and isinstance(cur.get("versionCode"), int):
                    previous_code = cur.get("versionCode")
            except Exception:
                pass
        now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        entries = history.get("entries") or []
        exists = any(
            isinstance(e, dict)
            and e.get("versionCode") == version_code
            and str(e.get("sha256") or "").lower() == sha
            and e.get("action") == "publish"
            for e in entries
        )
        if not exists:
            entries.append({
                "versionCode": version_code,
                "versionName": version,
                "sha256": sha,
                "size": size,
                "tag": str(manifest.get("tag") or ""),
                "publishedAt": str(manifest.get("publishedAt") or ""),
                "action": "publish",
                "previousVersionCode": previous_code,
                "activatedAt": now,
            })
            history["entries"] = entries
            hist_tmp = history_path + ".tmp." + str(os.getpid())
            with open(hist_tmp, "w", encoding="utf-8", newline="\n") as f:
                json.dump(history, f, ensure_ascii=False, indent=2)
                f.write("\n")
            os.replace(hist_tmp, history_path)

        # 原子替换当前清单
        fd, tmp_manifest = tempfile.mkstemp(prefix=".update.", suffix=".json", dir=channel_dir)
        try:
            with os.fdopen(fd, "wb") as f:
                f.write(raw)
                f.flush()
                os.fsync(f.fileno())
            os.replace(tmp_manifest, current_path)
        finally:
            try:
                if os.path.exists(tmp_manifest):
                    os.unlink(tmp_manifest)
            except OSError:
                pass

        # 清理本次 staging
        shutil.rmtree(staging, ignore_errors=True)
        print("ACTIVATE OK channel=%s versionCode=%d sha256=%s" % (
            args.channel, version_code, sha), flush=True)
    finally:
        try:
            fcntl.flock(lock_fd, fcntl.LOCK_UN)
        except OSError:
            pass
        os.close(lock_fd)


if __name__ == "__main__":
    main()
