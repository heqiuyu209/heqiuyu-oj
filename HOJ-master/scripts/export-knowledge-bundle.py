"""Export HOJ knowledge base, learning path, RAG vector store, problems/testcases, trainings, skill tree, team TRD, and media assets into a checksummed tar.gz bundle."""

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

OBJECTIVE_TABLES = [
    "objective_question",
    "objective_question_version",
    "objective_set",
    "paper",
]

TRAINING_TABLES = [
    "training",
    "training_problem",
    "mapping_training_category",
]

UPSERT_TAG_TABLES = ["tag"]
UPSERT_TRAINING_CATEGORY_TABLES = ["training_category"]
SKILL_TREE_TABLES = ["skill_tree_config"]
TEAM_TRD_TABLE = "algorithm_trd_snippet"
TEAM_TRD_WHERE = "visibility='TEAM'"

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


def dump_tables(container: str, database: str, tables: list[str], replace: bool = False, where: str | None = None) -> bytes:
    if not tables:
        return b""
    extra = []
    if replace:
        extra.append("--replace")
    if where is not None:
        extra.append(f'--where="{where}"')
    extra_args = " ".join(extra)
    table_args = " ".join(tables)
    dump_cmd = (
        f'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot '
        f'--default-character-set=utf8mb4 --single-transaction --hex-blob '
        f'--complete-insert --skip-triggers --no-create-info --no-tablespaces '
        f'{extra_args} {database} {table_args}'
    )
    return run_bytes("docker", "exec", container, "sh", "-c", dump_cmd, timeout=600)


def filtered_row_count(container: str, database: str, table: str, where: str) -> int:
    out = mysql_exec(container, database, f"SELECT COUNT(*) FROM `{table}` WHERE {where};")
    return int(out.strip())


def export_mysql_sql(
    container: str,
    database: str,
    replace_tables: list[str],
    upsert_tables: list[str],
    include_team_trd: bool,
) -> bytes:
    parts = [f"USE `{database}`;\nSET FOREIGN_KEY_CHECKS=0;\n".encode("utf-8")]
    if replace_tables:
        delete_sql = "".join(f"DELETE FROM `{t}`;\n" for t in reversed(replace_tables))
        parts.append(delete_sql.encode("utf-8"))
        parts.append(dump_tables(container, database, replace_tables))
    if upsert_tables:
        parts.append(dump_tables(container, database, upsert_tables, replace=True))
    if include_team_trd:
        parts.append(f"\nDELETE FROM `{TEAM_TRD_TABLE}` WHERE visibility = 'TEAM';\n".encode("utf-8"))
        parts.append(dump_tables(container, database, [TEAM_TRD_TABLE], where=TEAM_TRD_WHERE))
    parts.append(b"\nSET FOREIGN_KEY_CHECKS=1;\n")
    return b"".join(parts)


def export_rag_data(container: str) -> bytes:
    return run_bytes("docker", "exec", container, "python", "-c", RAG_SNAPSHOT_SCRIPT, timeout=600)


def export_container_dir(container: str, path: str) -> bytes | None:
    check_cmd = f"test -d {path} && ls -A {path} | head -n 1 || true"
    has_files = run_bytes("docker", "exec", container, "sh", "-c", check_cmd).decode("utf-8", errors="replace").strip()
    if not has_files:
        return None
    return run_bytes("docker", "exec", container, "tar", "-C", path, "-czf", "-", ".", timeout=600)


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
    parser.add_argument("--include-trainings", action="store_true")
    parser.add_argument("--include-objectives", action="store_true")
    parser.add_argument("--include-skill-tree", action="store_true")
    parser.add_argument("--include-team-trd", action="store_true")
    parser.add_argument("--include-files", action="store_true")
    parser.add_argument("--include-all", action="store_true")
    parser.add_argument("--skip-testcases", action="store_true")
    parser.add_argument("--skip-video-media", action="store_true")
    args = parser.parse_args()

    include_problems = args.include_problems or args.include_all
    include_trainings = args.include_trainings or args.include_all
    include_objectives = args.include_objectives or args.include_all
    include_skill_tree = args.include_skill_tree or args.include_all
    include_team_trd = args.include_team_trd or args.include_all
    include_files = args.include_files or args.include_all

    out_path = args.output.resolve()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_name(out_path.name + ".tmp")

    replace_candidates = list(KNOWLEDGE_TABLES)
    upsert_candidates = []
    if include_problems:
        replace_candidates.extend(PROBLEM_TABLES)
        upsert_candidates.extend(UPSERT_TAG_TABLES)
    if include_trainings:
        replace_candidates.extend(TRAINING_TABLES)
        upsert_candidates.extend(UPSERT_TRAINING_CATEGORY_TABLES)
    if include_objectives:
        replace_candidates.extend(OBJECTIVE_TABLES)
    if include_skill_tree:
        replace_candidates.extend(SKILL_TREE_TABLES)

    replace_tables = existing_tables(args.mysql_container, args.database, replace_candidates)
    upsert_tables = existing_tables(args.mysql_container, args.database, upsert_candidates)
    has_team_trd = include_team_trd and bool(existing_tables(args.mysql_container, args.database, [TEAM_TRD_TABLE]))
    if not replace_tables and not upsert_tables and not has_team_trd:
        raise SystemExit(f"No matching tables found in {args.mysql_container}/{args.database}")

    tables = replace_tables + upsert_tables + ([TEAM_TRD_TABLE] if has_team_trd else [])
    counts = table_counts(args.mysql_container, args.database, replace_tables + upsert_tables)
    filtered_counts = {}
    if has_team_trd:
        filtered_counts[TEAM_TRD_TABLE] = {
            "where": TEAM_TRD_WHERE,
            "count": filtered_row_count(args.mysql_container, args.database, TEAM_TRD_TABLE, TEAM_TRD_WHERE),
        }

    sql_bytes = export_mysql_sql(args.mysql_container, args.database, replace_tables, upsert_tables, has_team_trd)
    rag_bytes = export_rag_data(args.rag_container)
    media_bytes = None if args.skip_video_media else export_container_dir(args.backend_container, "/hoj/knowledge-media")
    testcase_bytes = None if (not include_problems or args.skip_testcases) else export_container_dir(args.backend_container, "/hoj/testcase")
    files_bytes = None if not include_files else export_container_dir(args.backend_container, "/hoj/file")

    members = [
        {"name": "mysql_knowledge.sql", "bytes": len(sql_bytes), "sha256": sha256_bytes(sql_bytes)},
        {"name": "rag_data.tar.gz", "bytes": len(rag_bytes), "sha256": sha256_bytes(rag_bytes)},
    ]
    optional_archives = [
        ("knowledge_media.tar.gz", media_bytes),
        ("problem_testcases.tar.gz", testcase_bytes),
        ("hoj_files.tar.gz", files_bytes),
    ]
    for name, payload in optional_archives:
        if payload is not None:
            members.append({"name": name, "bytes": len(payload), "sha256": sha256_bytes(payload)})

    manifest = {
        "formatVersion": 1,
        "createdAt": datetime.now(timezone.utc).isoformat(),
        "database": args.database,
        "tables": tables,
        "upsertTables": upsert_tables,
        "rowCounts": counts,
        "members": members,
    }
    if filtered_counts:
        manifest["filteredRowCounts"] = filtered_counts
    manifest_bytes = json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8")

    try:
        with tarfile.open(tmp_path, mode="w:gz") as tf:
            add_bytes(tf, "manifest.json", manifest_bytes)
            add_bytes(tf, "mysql_knowledge.sql", sql_bytes)
            add_bytes(tf, "rag_data.tar.gz", rag_bytes)
            for name, payload in optional_archives:
                if payload is not None:
                    add_bytes(tf, name, payload)
        os.replace(tmp_path, out_path)
    finally:
        if tmp_path.exists():
            tmp_path.unlink()

    print(f"EXPORTED bundle={out_path} size={out_path.stat().st_size}")
    print(f"TABLES={len(tables)} ROW_COUNTS={json.dumps(counts, ensure_ascii=False)}")
    if filtered_counts:
        print(f"FILTERED_ROWS={json.dumps(filtered_counts, ensure_ascii=False)}")
    print("MEMBERS=" + ", ".join(f"{m['name']}({m['bytes']}B)" for m in members))


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
