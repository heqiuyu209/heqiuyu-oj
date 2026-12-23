"""Export HOJ knowledge base, learning path, RAG vector store, and video assets into a checksummed tar.gz bundle."""

import argparse
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile


KNOWLEDGE_TABLES = [
    "knowledge_document",
    "knowledge_version",
    "knowledge_source",
    "knowledge_pdf_layout",
    "knowledge_lecture_source",
    "knowledge_video_source",
    "knowledge_video_import",
    "knowledge_job",
    "knowledge_command",
    "knowledge_learning_path_config",
]

PROBLEM_TABLES = [
    "problem",
    "problem_case",
    "problem_language",
    "problem_tag",
]

RAG_SNAPSHOT_SCRIPT = r"""
import os, pathlib, shutil, sqlite3, tarfile, tempfile, io

data = pathlib.Path('/data')
if not data.exists():
    raise SystemExit('Missing /data directory in RAG container')

with tempfile.TemporaryDirectory() as tmp:
    stage = pathlib.Path(tmp) / 'data'
    stage.mkdir(parents=True, exist_ok=True)
    for item in data.iterdir():
        dest = stage / item.name
        if item.is_file() and item.suffix == '.sqlite3':
            src_conn = sqlite3.connect(str(item))
            dst_conn = sqlite3.connect(str(dest))
            try:
                src_conn.backup(dst_conn)
            finally:
                dst_conn.close()
                src_conn.close()
        elif item.is_dir() and item.name == 'qdrant':
            shutil.copytree(item, dest)
        elif item.is_file():
            shutil.copy2(item, dest)
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode='w:gz') as tf:
        for root, dirs, files in os.walk(stage):
            dirs.sort()
            files.sort()
            for name in files:
                full = pathlib.Path(root) / name
                rel = full.relative_to(stage).as_posix()
                tf.add(full, arcname=rel)
    import sys
    sys.stdout.buffer.write(buf.getvalue())
"""


def run_bytes(*args, input_bytes=None, timeout=600):
    res = subprocess.run(args, input=input_bytes, capture_output=True, timeout=timeout)
    if res.returncode != 0:
        err = res.stderr.decode("utf-8", errors="replace").strip()
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(args[:4])} ... {err[:400]}")
    return res.stdout


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def mysql_exec(container: str, database: str, sql: str) -> str:
    cmd = (
        f'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot '
        f'--default-character-set=utf8mb4 --batch --skip-column-names --raw {database}'
    )
    out = run_bytes("docker", "exec", "-i", container, "sh", "-c", cmd, input_bytes=sql.encode("utf-8"))
    return out.decode("utf-8", errors="replace").strip()


def existing_tables(container: str, database: str, candidates: list[str]) -> list[str]:
    quoted = ",".join(f"'{t}'" for t in candidates)
    out = mysql_exec(
        container,
        database,
        f"SELECT table_name FROM information_schema.tables WHERE table_schema='{database}' AND table_name IN ({quoted});",
    )
    found = {line.strip() for line in out.splitlines() if line.strip()}
    return [t for t in candidates if t in found]


def table_counts(container: str, database: str, tables: list[str]) -> dict[str, int]:
    counts: dict[str, int] = {}
    if not tables:
        return counts
    query = " UNION ALL ".join(f"SELECT '{t}', COUNT(*) FROM `{t}`" for t in tables) + ";"
    out = mysql_exec(container, database, query)
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) == 2:
            counts[parts[0]] = int(parts[1])
    return counts


def export_mysql_sql(container: str, database: str, tables: list[str]) -> bytes:
    table_args = " ".join(tables)
    dump_cmd = (
        f'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot '
        f'--default-character-set=utf8mb4 --single-transaction --hex-blob '
        f'--complete-insert --skip-triggers --no-create-info --no-tablespaces '
        f'{database} {table_args}'
    )
    dump_bytes = run_bytes("docker", "exec", container, "sh", "-c", dump_cmd, timeout=600)
    header_lines = [
        f"USE `{database}`;",
        "SET FOREIGN_KEY_CHECKS=0;",
    ]
    for t in reversed(tables):
        header_lines.append(f"DELETE FROM `{t}`;")
    header = ("\n".join(header_lines) + "\n").encode("utf-8")
    footer = b"\nSET FOREIGN_KEY_CHECKS=1;\n"
    return header + dump_bytes + footer


def export_rag_data(container: str) -> bytes:
    return run_bytes("docker", "exec", container, "python", "-c", RAG_SNAPSHOT_SCRIPT, timeout=600)


def export_video_media(container: str) -> bytes | None:
    check_cmd = "test -d /hoj/knowledge-media && ls -A /hoj/knowledge-media | head -n 1 || true"
    has_files = run_bytes("docker", "exec", container, "sh", "-c", check_cmd).decode("utf-8", errors="replace").strip()
    if not has_files:
        return None
    return run_bytes("docker", "exec", container, "tar", "-C", "/hoj/knowledge-media", "-czf", "-", ".", timeout=600)


def add_bytes(tf: tarfile.TarFile, name: str, data: bytes):
    info = tarfile.TarInfo(name=name)
    info.size = len(data)
    info.mtime = int(datetime.now(timezone.utc).timestamp())
    info.mode = 0o644
    tf.addfile(info, io.BytesIO(data))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--mysql-container", default="hoj-master-hoj-mysql-1")
    parser.add_argument("--rag-container", default="hoj-master-hoj-rag-1")
    parser.add_argument("--backend-container", default="hoj-master-hoj-backend-1")
    parser.add_argument("--database", default="hoj")
    parser.add_argument("--include-problems", action="store_true")
    parser.add_argument("--skip-video-media", action="store_true")
    args = parser.parse_args()

    out_path = args.output.resolve()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_name(out_path.name + ".tmp")

    candidates = list(KNOWLEDGE_TABLES)
    if args.include_problems:
        candidates.extend(PROBLEM_TABLES)

    tables = existing_tables(args.mysql_container, args.database, candidates)
    if not tables:
        raise SystemExit(f"No knowledge tables found in {args.mysql_container}/{args.database}")

    counts = table_counts(args.mysql_container, args.database, tables)
    sql_bytes = export_mysql_sql(args.mysql_container, args.database, tables)
    rag_bytes = export_rag_data(args.rag_container)
    media_bytes = None if args.skip_video_media else export_video_media(args.backend_container)

    members = [
        {"name": "mysql_knowledge.sql", "bytes": len(sql_bytes), "sha256": sha256_bytes(sql_bytes)},
        {"name": "rag_data.tar.gz", "bytes": len(rag_bytes), "sha256": sha256_bytes(rag_bytes)},
    ]
    if media_bytes is not None:
        members.append({"name": "knowledge_media.tar.gz", "bytes": len(media_bytes), "sha256": sha256_bytes(media_bytes)})

    manifest = {
        "formatVersion": 1,
        "createdAt": datetime.now(timezone.utc).isoformat(),
        "database": args.database,
        "tables": tables,
        "rowCounts": counts,
        "members": members,
    }
    manifest_bytes = json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8")

    try:
        with tarfile.open(tmp_path, mode="w:gz") as tf:
            add_bytes(tf, "manifest.json", manifest_bytes)
            add_bytes(tf, "mysql_knowledge.sql", sql_bytes)
            add_bytes(tf, "rag_data.tar.gz", rag_bytes)
            if media_bytes is not None:
                add_bytes(tf, "knowledge_media.tar.gz", media_bytes)
        os.replace(tmp_path, out_path)
    finally:
        if tmp_path.exists():
            tmp_path.unlink()

    print(f"EXPORTED bundle={out_path} size={out_path.stat().st_size}")
    print(f"TABLES={len(tables)} ROW_COUNTS={json.dumps(counts, ensure_ascii=False)}")
    print("MEMBERS=" + ", ".join(f"{m['name']}({m['bytes']}B)" for m in members))


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
