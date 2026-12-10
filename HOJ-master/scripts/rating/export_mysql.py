"""Export completed individual programming attempts and settled standings using SELECT only."""
import argparse
import csv
import json
import os
from datetime import datetime, timedelta, timezone
from pathlib import Path


def export(args):
    import pymysql

    db_zone = timezone(timedelta(hours=args.db_utc_offset))
    as_of = datetime.fromisoformat(args.as_of.replace("Z", "+00:00"))
    if as_of.tzinfo is None:
        raise ValueError("as-of must include a timezone offset")
    boundary = as_of.astimezone(db_zone).replace(tzinfo=None)
    # Credentials are taken from environment variables, never included in export or command arguments.
    connection = pymysql.connect(host=os.environ.get("HOJ_RATING_DB_HOST", "127.0.0.1"),
        port=int(os.environ.get("HOJ_RATING_DB_PORT", "13306")), user=os.environ["HOJ_RATING_DB_USER"],
        password=os.environ["HOJ_RATING_DB_PASSWORD"], database=os.environ.get("HOJ_RATING_DB_NAME", "hoj"),
        charset="utf8mb4", autocommit=False, cursorclass=pymysql.cursors.DictCursor,
        connect_timeout=10, read_timeout=120)
    standings_sql = """
        SELECT c.id AS cid,h.uid,c.start_time AS started_at,c.end_time AS ended_at,h.place
        FROM site_rating_history h JOIN contest c ON h.source_key=CONCAT('CONTEST:',c.id)
        WHERE h.type='contest' AND c.rated=1 AND c.visible=1 AND c.is_group=0 AND c.gid IS NULL
          AND c.start_time IS NOT NULL AND c.end_time<=%s
        ORDER BY c.end_time,c.id,h.place,h.uid
    """
    attempts_sql = """
        SELECT a.uid,a.pid,a.cid,CONCAT('contest:',a.cid) AS session_id,
               c.start_time AS started_at,c.end_time AS ended_at,
               COALESCE((SELECT h.rating FROM site_rating_history h
                   WHERE h.uid=a.uid AND h.type='contest' AND h.occurred_at<=c.start_time
                   ORDER BY h.occurred_at DESC,CAST(SUBSTRING(h.source_key,9) AS UNSIGNED) DESC LIMIT 1),%s) AS rating_at_start,
               a.solved,'contest' AS context
        FROM (
            SELECT j.uid,j.pid,j.cid,MAX(j.status=0) AS solved
            FROM judge j JOIN contest c ON c.id=j.cid
            JOIN problem p ON p.id=j.pid JOIN user_info u ON u.uuid=j.uid
            WHERE j.paper_run_id IS NULL AND j.gid IS NULL AND j.status IN (-3,-1,0,1,2,3,8)
              AND j.submit_time>=c.start_time AND j.submit_time<c.end_time AND c.end_time<=%s
              AND c.rated=1 AND c.visible=1 AND c.is_group=0 AND c.gid IS NULL AND c.type=0
              AND j.uid<>c.uid AND u.status=0 AND (p.author IS NULL OR p.author<>u.username)
              AND NOT EXISTS (SELECT 1 FROM contest_paper cp WHERE cp.contest_id=c.id)
              AND EXISTS (SELECT 1 FROM site_rating_history h WHERE h.uid=j.uid AND h.type='contest' AND h.source_key=CONCAT('CONTEST:',c.id))
            GROUP BY j.uid,j.pid,j.cid
        ) a JOIN contest c ON c.id=a.cid
        ORDER BY c.start_time,a.cid,a.uid,a.pid
    """
    args.out.mkdir(parents=True, exist_ok=True)
    files = [("contests.csv", standings_sql, (boundary,), ["cid", "uid", "started_at", "ended_at", "place"]),
             ("events.csv", attempts_sql, (args.initial_rating, boundary), ["uid", "pid", "session_id", "started_at", "ended_at", "rating_at_start", "solved", "context"])]
    summary = {}
    try:
        with connection.cursor() as cursor:
            cursor.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ")
            cursor.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY")
            for name, query, parameters, fields in files:
                cursor.execute(query, parameters)
                rows = cursor.fetchall()
                with (args.out / name).open("w", encoding="utf-8", newline="") as handle:
                    writer = csv.DictWriter(handle, fieldnames=fields)
                    writer.writeheader()
                    for row in rows:
                        for key in ("started_at", "ended_at"):
                            row[key] = row[key].replace(tzinfo=db_zone).isoformat()
                        writer.writerow({key: row[key] for key in fields})
                summary[name] = len(rows)
        connection.rollback()
    finally:
        connection.close()
    metadata = {"as_of": as_of.isoformat(), "db_utc_offset": args.db_utc_offset, "initial_rating": args.initial_rating,
                "rows": summary, "scope": "attempted individual ACM programming tasks; latest settled/rejudged history snapshot",
                "label": "full AC by contest end; compile-only/system/pending outcomes excluded",
                "rating_at_start": "latest contest rating whose occurred_at is no later than contest start",
                "note": "Historical knowledge before rejudges is not reconstructable from current tables; archive exports for prospective evaluation."}
    (args.out / "export-metadata.json").write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return metadata


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--as-of", required=True, help="export only contests completed by this timezone-aware timestamp")
    parser.add_argument("--db-utc-offset", type=float, default=8, help="offset used by MySQL DATETIME fields")
    parser.add_argument("--initial-rating", type=int, default=1400)
    parser.add_argument("--out", type=Path, default=Path(__file__).parent / "data")
    args = parser.parse_args()
    try:
        print(json.dumps(export(args), ensure_ascii=False, indent=2))
    except Exception as error:
        parser.exit(2, f"export: {type(error).__name__}: {error}\n")
