"""Validate and idempotently import a HOJ knowledge/RAG bundle into target Docker containers."""

import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import subprocess
import sys
import tarfile
import time


def run_bytes(*args, input_bytes=None, timeout=600, check=True):
    res = subprocess.run(args, input=input_bytes, capture_output=True, timeout=timeout)
    if check and res.returncode != 0:
        err = res.stderr.decode("utf-8", errors="replace").strip()
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(args[:4])} ... {err[:400]}")
    return res


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def validate_safe_tar_member(name: str):
    if not name or "\x00" in name or name.startswith("/") or name.startswith("\\"):
        raise RuntimeError(f"Unsafe archive entry path: {name!r}")
    parts = PurePosixPath(name.replace("\\", "/")).parts
    if any(part == ".." for part in parts):
        raise RuntimeError(f"Archive path traversal rejected: {name!r}")


def validate_nested_tar(data: bytes, label: str):
    import io
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as inner:
        for member in inner.getmembers():
            validate_safe_tar_member(member.name)
            if member.issym() or member.islnk():
                raise RuntimeError(f"Symlink/hardlink rejected in {label}: {member.name!r}")


def read_and_verify_bundle(bundle_path: Path):
    if not bundle_path.is_file():
        raise RuntimeError(f"Bundle not found: {bundle_path}")
    payloads: dict[str, bytes] = {}
    with tarfile.open(bundle_path, mode="r:gz") as tf:
        for member in tf.getmembers():
            validate_safe_tar_member(member.name)
            if not member.isfile():
                raise RuntimeError(f"Unexpected non-file entry in bundle: {member.name}")
            extracted = tf.extractfile(member)
            if extracted is None:
                raise RuntimeError(f"Unreadable entry in bundle: {member.name}")
            payloads[member.name] = extracted.read()

    if "manifest.json" not in payloads:
        raise RuntimeError("Bundle missing manifest.json")
    manifest = json.loads(payloads["manifest.json"].decode("utf-8"))
    if manifest.get("formatVersion") != 1:
        raise RuntimeError(f"Unsupported bundle formatVersion: {manifest.get('formatVersion')}")

    for entry in manifest.get("members", []):
        name = entry["name"]
        if name not in payloads:
            raise RuntimeError(f"Bundle missing declared member: {name}")
        data = payloads[name]
        if len(data) != entry["bytes"]:
            raise RuntimeError(f"Size mismatch for {name}: expected {entry['bytes']}, got {len(data)}")
        digest = sha256_bytes(data)
        if digest != entry["sha256"]:
            raise RuntimeError(f"SHA-256 mismatch for {name}: expected {entry['sha256']}, got {digest}")
        if name.endswith(".tar.gz"):
            validate_nested_tar(data, name)

    return manifest, payloads


def mysql_exec(container: str, database: str, sql_bytes: bytes) -> str:
    cmd = (
        f'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot '
        f'--default-character-set=utf8mb4 --batch --skip-column-names --raw {database}'
    )
    res = run_bytes("docker", "exec", "-i", container, "sh", "-c", cmd, input_bytes=sql_bytes)
    return res.stdout.decode("utf-8", errors="replace").strip()


def wait_rag_healthy(container: str, timeout_s: int = 180):
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        res = run_bytes(
            "docker", "inspect", "--format", "{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}",
            container, check=False,
        )
        status = res.stdout.decode("utf-8", errors="replace").strip()
        if status in ("healthy", "running"):
            if status == "healthy":
                return
        time.sleep(3)
    raise RuntimeError(f"RAG container {container} did not become healthy within {timeout_s}s")


def restore_rag_volume(container: str, rag_bytes: bytes, restart_rag: bool):
    volume_out = run_bytes(
        "docker", "inspect", "--format",
        '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Name}}{{end}}{{end}}',
        container,
    ).stdout.decode("utf-8", errors="replace").strip()
    if not volume_out:
        raise RuntimeError(f"Could not determine /data Docker volume for {container}")
    image_name = run_bytes("docker", "inspect", "--format", "{{.Config.Image}}", container).stdout.decode("utf-8", errors="replace").strip()

    if restart_rag:
        run_bytes("docker", "stop", container, timeout=60)
    try:
        swap_cmd = (
            "set -e; "
            "rm -rf /data.next /data.prev; "
            "mkdir -p /data.next; "
            "tar -C /data.next -xzf -; "
            "chown -R 10001:10001 /data.next; "
            "find /data -mindepth 1 -maxdepth 1 -exec rm -rf {} +; "
            "cp -a /data.next/. /data/; "
            "chown -R 10001:10001 /data; "
            "rm -rf /data.next"
        )
        run_bytes(
            "docker", "run", "--rm", "-i", "--user", "0:0",
            "-v", f"{volume_out}:/data",
            "--entrypoint", "sh",
            image_name, "-c", swap_cmd,
            input_bytes=rag_bytes, timeout=600,
        )
    finally:
        if restart_rag:
            run_bytes("docker", "start", container, timeout=60)
    if restart_rag:
        wait_rag_healthy(container)


ALLOWED_FILTERED_CHECKS = {
    ("algorithm_trd_snippet", "visibility='TEAM'"),
}


def restore_container_dir(container: str, path: str, archive_bytes: bytes):
    cmd = f"set -e; mkdir -p {path}; tar -C {path} -xzf -"
    run_bytes("docker", "exec", "-i", container, "sh", "-c", cmd, input_bytes=archive_bytes, timeout=600)


def verify_row_counts(
    container: str,
    database: str,
    expected: dict[str, int],
    upsert_tables: set[str] | None = None,
    filtered_expected: dict[str, dict] | None = None,
):
    upsert_set = upsert_tables or set()
    mismatches = []
    if expected:
        tables = list(expected.keys())
        query = " UNION ALL ".join(f"SELECT '{t}', COUNT(*) FROM `{t}`" for t in tables) + ";"
        out = mysql_exec(container, database, query.encode("utf-8"))
        actual = {}
        for line in out.splitlines():
            parts = line.split("\t")
            if len(parts) == 2:
                actual[parts[0]] = int(parts[1])
        for t, want in expected.items():
            got = actual.get(t)
            if t in upsert_set:
                if got is None or got < want:
                    mismatches.append(f"{t}: expected>={want}, actual={got}")
            elif got != want:
                mismatches.append(f"{t}: expected={want}, actual={got}")
    for table, spec in (filtered_expected or {}).items():
        where = spec.get("where", "")
        want = int(spec.get("count", 0))
        if (table, where) not in ALLOWED_FILTERED_CHECKS:
            raise RuntimeError(f"Rejected disallowed filtered row check: {table} WHERE {where!r}")
        out = mysql_exec(container, database, f"SELECT COUNT(*) FROM `{table}` WHERE {where};".encode("utf-8"))
        got = int(out.strip())
        if got != want:
            mismatches.append(f"{table}({where}): expected={want}, actual={got}")
    if mismatches:
        raise RuntimeError("Post-import row count mismatch: " + "; ".join(mismatches))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--mysql-container", default="hoj-master-hoj-mysql-1")
    parser.add_argument("--rag-container", default="hoj-master-hoj-rag-1")
    parser.add_argument("--backend-container", default="hoj-master-hoj-backend-1")
    parser.add_argument("--database", default="hoj")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--skip-rag", action="store_true", help="Skip restoring RAG vector volume (for OJ-only deployments without hoj-rag)")
    parser.add_argument("--skip-video-media", action="store_true")
    parser.add_argument("--skip-testcases", action="store_true")
    parser.add_argument("--skip-files", action="store_true")
    parser.add_argument("--skip-rag-restart", action="store_true")
    args = parser.parse_args()

    manifest, payloads = read_and_verify_bundle(args.bundle.resolve())
    filtered_rows = manifest.get("filteredRowCounts") or {}
    upsert_tables = set(manifest.get("upsertTables") or [])
    print(f"VERIFIED formatVersion={manifest['formatVersion']} createdAt={manifest['createdAt']}")
    print("MEMBERS_OK=" + ", ".join(f"{m['name']}({m['bytes']}B, sha256={m['sha256'][:12]})" for m in manifest["members"]))
    print("EXPECTED_ROWS=" + json.dumps(manifest["rowCounts"], ensure_ascii=False))
    if filtered_rows:
        print("FILTERED_ROWS=" + json.dumps(filtered_rows, ensure_ascii=False))

    if args.dry_run:
        print("DRY_RUN_OK (no containers modified)")
        return

    mysql_exec(args.mysql_container, args.database, payloads["mysql_knowledge.sql"])
    if not args.skip_rag:
        restore_rag_volume(args.rag_container, payloads["rag_data.tar.gz"], not args.skip_rag_restart)
    if "knowledge_media.tar.gz" in payloads and not args.skip_video_media:
        restore_container_dir(args.backend_container, "/hoj/knowledge-media", payloads["knowledge_media.tar.gz"])
    if "problem_testcases.tar.gz" in payloads and not args.skip_testcases:
        restore_container_dir(args.backend_container, "/hoj/testcase", payloads["problem_testcases.tar.gz"])
    if "hoj_files.tar.gz" in payloads and not args.skip_files:
        restore_container_dir(args.backend_container, "/hoj/file", payloads["hoj_files.tar.gz"])
    verify_row_counts(args.mysql_container, args.database, manifest["rowCounts"], upsert_tables, filtered_rows)
    print("IMPORT_VERIFIED_OK")


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
