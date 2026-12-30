import hashlib
import hmac
import json
import os
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

HOJ_URL = "http://127.0.0.1:6688"
GUARD_URL = "http://127.0.0.1:18080"
GUARD_COMPOSE = r"D:\AlgoYu-Guard\compose.yaml"
MYSQL_CONTAINER = "hoj-master-hoj-mysql-1"
MYSQL_PASS = "hoj-local-dev"
BACKEND_CONTAINER = "hoj-master-hoj-backend-1"
ANALYZER_CONTAINER = "algoyu-guard-analyzer"

ADMIN_KEY_ID = "guard-admin-dev-k1"
ADMIN_SECRET = "dev-admin-secret-change-in-prod-2026"
TEST_PASS = "GuardPass123"

CPP_AB_SOLUTION = r"""#include <iostream>
#include <vector>
using namespace std;

long long compute_sum(const vector<long long>& vals) {
    long long acc = 0;
    for (size_t i = 0; i < vals.size(); ++i) {
        if (vals[i] >= 0) {
            acc += vals[i];
        } else {
            acc -= (-vals[i]);
        }
    }
    return acc;
}

int main() {
    long long a = 0, b = 0;
    if (!(cin >> a >> b)) {
        return 0;
    }
    vector<long long> vals;
    vals.push_back(a);
    vals.push_back(b);
    long long ans = compute_sum(vals);
    cout << ans << "\n";
    return 0;
}
"""


def mysql_exec(sql, fetch=False):
    cmd = ["docker", "exec", "-i", MYSQL_CONTAINER, "mysql", "-uroot", f"-p{MYSQL_PASS}", "-N", "-B", "hoj"]
    res = subprocess.run(cmd, input=sql.encode("utf-8"), capture_output=True, timeout=15)
    if res.returncode != 0:
        raise RuntimeError(f"mysql failed: {res.stderr.decode('utf-8', errors='replace')}")
    return res.stdout.decode("utf-8", errors="replace").strip() if fetch else ""


def guard_admin_get(path_with_query):
    ts = str(int(time.time() * 1000))
    body_sha = hashlib.sha256(b"").hexdigest()
    canonical = f"GET\n{path_with_query}\n{ts}\n\n{body_sha}"
    sig = "v1=" + hmac.new(ADMIN_SECRET.encode("utf-8"), canonical.encode("utf-8"), hashlib.sha256).hexdigest()
    req = urllib.request.Request(
        GUARD_URL + path_with_query,
        headers={
            "X-Guard-Key-Id": ADMIN_KEY_ID,
            "X-Guard-Timestamp": ts,
            "X-Guard-Signature": sig,
        },
        method="GET",
    )
    with urllib.request.urlopen(req, timeout=5.0) as resp:
        return resp.status, json.loads(resp.read().decode("utf-8"))


def hoj_request(method, path, payload=None, token=None, timeout=10.0):
    data = None if payload is None else json.dumps(payload).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = token
    req = urllib.request.Request(HOJ_URL + path, data=data, headers=headers, method=method)
    t0 = time.monotonic()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            ms = (time.monotonic() - t0) * 1000.0
            return resp.status, json.loads(resp.read().decode("utf-8")), resp.headers.get("Authorization"), ms
    except urllib.error.HTTPError as e:
        ms = (time.monotonic() - t0) * 1000.0
        raw = e.read().decode("utf-8", errors="replace")
        try:
            body = json.loads(raw)
        except Exception:
            body = {"raw": raw}
        return e.code, body, e.headers.get("Authorization"), ms


def login(username, password=TEST_PASS):
    http_code, body, token, _ = hoj_request("POST", "/api/login", {"username": username, "password": password})
    assert http_code == 200 and body.get("status") == 200 and token, f"login failed for {username}: {http_code} {body}"
    return token


def wait_judge_done(submit_id, timeout_s=25.0):
    deadline = time.monotonic() + timeout_s
    last = None
    while time.monotonic() < deadline:
        code, body, _, _ = hoj_request("GET", f"/api/get-submission-detail?submitId={submit_id}")
        if code == 200 and body.get("status") == 200:
            sub = (body.get("data") or {}).get("submission") or {}
            st = sub.get("status")
            last = sub
            if st is not None and st not in (5, 6, 7, 9):
                return sub
        time.sleep(0.5)
    raise AssertionError(f"submission {submit_id} did not finish judging in time: {last}")


def inspect_analyzer_submission(actor_id, timeout_s=10.0):
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        with tempfile.TemporaryDirectory() as tmp:
            for fn in ("analyzer.db", "analyzer.db-wal", "analyzer.db-shm"):
                subprocess.run(
                    ["docker", "cp", f"{ANALYZER_CONTAINER}:/data/{fn}", os.path.join(tmp, fn)],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                )
            db_path = os.path.join(tmp, "analyzer.db")
            if os.path.exists(db_path):
                conn = sqlite3.connect(db_path)
                conn.row_factory = sqlite3.Row
                row = conn.execute(
                    "SELECT actor_id, language, language_family, parser_mode, ast_node_count "
                    "FROM submissions WHERE actor_id=? ORDER BY id DESC LIMIT 1",
                    (actor_id,),
                ).fetchone()
                conn.close()
                if row is not None:
                    return dict(row)
        time.sleep(0.5)
    return None


def wait_guard_ready(timeout_s=20.0):
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(GUARD_URL + "/healthz", timeout=2.0) as r:
                if r.status == 200:
                    return
        except Exception:
            pass
        time.sleep(0.4)
    raise RuntimeError("guard-gateway failed to recover")


def container_started_at(name):
    res = subprocess.run(
        ["docker", "inspect", "-f", "{{.State.StartedAt}}", name],
        capture_output=True, text=True, check=True,
    )
    return res.stdout.strip()


def poll_guard_audits(actor_id, scene=None, min_total=1, timeout_s=6.0):
    deadline = time.monotonic() + timeout_s
    last = {"items": [], "total": 0}
    while time.monotonic() < deadline:
        _, raw = guard_admin_get("/v1/audit/decisions?limit=200")
        matched = [
            it for it in raw.get("items", [])
            if it.get("actor_id") == actor_id and (scene is None or it.get("scene") == scene)
        ]
        last = {"items": matched, "total": len(matched)}
        if last["total"] >= min_total:
            return last
        time.sleep(0.25)
    return last


def main():
    tag = uuid.uuid4().hex[:6]
    norm_uid = f"gnorm{tag}"
    norm_user = f"gn_{tag}"
    cnt_uid = f"gcnt{tag}"
    cnt_user = f"gc_{tag}"
    pw_md5 = hashlib.md5(TEST_PASS.encode("utf-8")).hexdigest()
    cid = None
    guard_stopped = False

    try:
        setup_sql = f"""
        INSERT INTO user_info (uuid, username, password, realname, status, credential_version)
        VALUES
          ('{norm_uid}', '{norm_user}', '{pw_md5}', 'Guard Normal', 0, 0),
          ('{cnt_uid}', '{cnt_user}', '{pw_md5}', 'Guard Contest', 0, 0);
        INSERT INTO user_record (uid) VALUES ('{norm_uid}'), ('{cnt_uid}');
        INSERT INTO user_role (uid, role_id) VALUES ('{norm_uid}', 1002), ('{cnt_uid}', 1002);
        INSERT INTO contest (uid, author, title, type, auth, start_time, end_time, duration, visible, status)
        VALUES ('1', 'root', 'Guard Drill {tag}', 0, 0,
                DATE_SUB(NOW(), INTERVAL 10 MINUTE), DATE_ADD(NOW(), INTERVAL 60 MINUTE), 4200, 1, 0);
        SELECT LAST_INSERT_ID();
        """
        cid = int(mysql_exec(setup_sql, fetch=True).splitlines()[-1].strip())
        mysql_exec(f"INSERT INTO ai_contest_entry (uid, cid) VALUES ('{cnt_uid}', {cid});")
        print(f"[SETUP] tag={tag} norm={norm_user}({norm_uid}) contest_user={cnt_user}({cnt_uid}) cid={cid}")

        norm_tok = login(norm_user)
        cnt_tok = login(cnt_user)
        backend_started_before = container_started_at(BACKEND_CONTAINER)

        # ---- Stage A: Normal Dual-Stack Operation ----
        submit_payload = {
            "pid": "P1000",
            "language": "C++ 17 With O2",
            "code": CPP_AB_SOLUTION,
            "cid": 0,
            "isRemote": False,
        }
        code, body, _, ms = hoj_request("POST", "/api/submit-problem-judge", submit_payload, token=norm_tok)
        assert code == 200 and body.get("status") == 200, f"Stage A submit failed: {code} {body}"
        submit_id = body["data"]["submitId"]
        sub = wait_judge_done(submit_id)
        assert sub.get("status") == 0, f"Stage A expected AC (0), got {sub}"
        print(f"[PASS] Stage A.1: Normal submit_code ALLOW & AC (submitId={submit_id}, judger={sub.get('judger')}, http_ms={ms:.1f})")

        audits = poll_guard_audits(norm_uid, scene="submit_code", min_total=1)
        assert audits and audits["total"] >= 1, f"missing submit_code audit: {audits}"
        assert any(it.get("verdict") == "ALLOW" for it in audits["items"]), f"expected ALLOW audit: {audits}"

        an_row = inspect_analyzer_submission(norm_uid)
        assert an_row is not None, "guard-analyzer did not persist submission"
        assert an_row["language"] == "cpp", f"expected normalized language cpp, got {an_row}"
        assert an_row["parser_mode"] != "lexical_fallback", f"analyzer fell back to lexical mode: {an_row}"
        assert an_row["ast_node_count"] >= 45, f"expected >=45 AST nodes, got {an_row}"
        print(f"[PASS] Stage A.2: Analyzer AST verified (lang={an_row['language']}, parser_mode={an_row['parser_mode']}, nodes={an_row['ast_node_count']})")

        statuses = []
        throttle_msg = ""
        for i in range(12):
            c, b, _, _ = hoj_request("POST", "/api/submit-problem-judge", submit_payload, token=norm_tok)
            statuses.append(b.get("status"))
            if b.get("status") == 429 and not throttle_msg:
                throttle_msg = b.get("msg", "")
        assert 429 in statuses and "retry_after_ms=" in throttle_msg, f"expected 429 THROTTLE with retry_after_ms, got {statuses} msg={throttle_msg}"
        print(f"[PASS] Stage A.3: Burst submit_code triggered THROTTLE (statuses={statuses}, msg='{throttle_msg}')")

        ai_req = {"messages": [{"role": "user", "content": "给我讲讲 A+B 思路"}]}
        c_ai, b_ai, _, ai_ms = hoj_request("POST", "/api/ai/chat", ai_req, token=cnt_tok)
        assert b_ai.get("status") == 403, f"expected 403 for contest ai_chat, got {c_ai} {b_ai}"
        ai_audits = poll_guard_audits(cnt_uid, scene="ai_chat", min_total=1)
        assert ai_audits["total"] == 1, f"expected exactly 1 ai_chat audit per request, got {ai_audits}"
        item = ai_audits["items"][0]
        assert item["verdict"] == "REJECT" and item["reason_code"] == "CONTEST_AI_DISABLED", f"unexpected contest audit: {item}"
        print(f"[PASS] Stage A.4: Contest ai_chat REJECT (audits=1, reason={item['reason_code']}, http_ms={ai_ms:.1f})")

        # ---- Stage B: Real Outage Drill ----
        subprocess.run(["docker", "compose", "-f", GUARD_COMPOSE, "stop", "guard-gateway"], check=True)
        guard_stopped = True
        print("[DRILL] guard-gateway stopped")

        # Use fresh problem/time gap for HOJ local 5s rate limit
        time.sleep(5.2)
        c_fo, b_fo, _, fo_ms = hoj_request("POST", "/api/submit-problem-judge", submit_payload, token=norm_tok)
        assert c_fo == 200 and b_fo.get("status") == 200, f"Stage B Fail-Open submit failed: {c_fo} {b_fo}"
        fo_submit_id = b_fo["data"]["submitId"]
        fo_sub = wait_judge_done(fo_submit_id)
        assert fo_sub.get("status") == 0, f"Stage B Fail-Open expected AC, got {fo_sub}"
        print(f"[PASS] Stage B.1: Outage submit_code Fail-Open & AC (submitId={fo_submit_id}, http_ms={fo_ms:.1f})")

        c_fc, b_fc, _, fc_ms = hoj_request("POST", "/api/ai/chat", ai_req, token=cnt_tok)
        assert b_fc.get("status") == 403 and c_fc != 500, f"Stage B contest ai_chat must Fail-Closed 403: {c_fc} {b_fc}"
        print(f"[PASS] Stage B.2: Outage contest ai_chat Fail-Closed 403 (http_ms={fc_ms:.1f}, msg='{b_fc.get('msg','')}')")

        c_nfo, b_nfo, _, nfo_ms = hoj_request("POST", "/api/ai/chat", ai_req, token=norm_tok)
        assert c_nfo == 200 and b_nfo.get("status") not in (500, 403), f"Stage B non-contest ai_chat must Fail-Open: {c_nfo} {b_nfo}"
        print(f"[PASS] Stage B.3: Outage non-contest ai_chat Fail-Open (biz_status={b_nfo.get('status')}, http_ms={nfo_ms:.1f}, msg='{b_nfo.get('msg','')}')")

        # ---- Stage C: Auto-Recovery Drill (no hoj-backend restart) ----
        subprocess.run(["docker", "compose", "-f", GUARD_COMPOSE, "start", "guard-gateway"], check=True)
        guard_stopped = False
        wait_guard_ready()
        backend_started_after = container_started_at(BACKEND_CONTAINER)
        assert backend_started_before == backend_started_after, "hoj-backend unexpectedly restarted!"

        before_cnt = poll_guard_audits(norm_uid, scene="submit_code", min_total=1)["total"]
        c_rec, b_rec, _, rec_ms = hoj_request("POST", "/api/submit-problem-judge", submit_payload, token=norm_tok)
        assert b_rec.get("status") == 429 and "retry_after_ms=" in b_rec.get("msg", ""), f"Stage C did not resume THROTTLE: {c_rec} {b_rec}"
        after_audits = poll_guard_audits(norm_uid, scene="submit_code", min_total=before_cnt + 1)
        assert after_audits["total"] >= before_cnt + 1, f"Stage C missing new audit after recovery: before={before_cnt} after={after_audits['total']}"
        print(f"[PASS] Stage C: Auto-recovery without backend restart (status=429, http_ms={rec_ms:.1f}, audits={before_cnt}->{after_audits['total']})")

        # Contest ai_chat also resumes Guard REJECT audit
        c_cai2, b_cai2, _, _ = hoj_request("POST", "/api/ai/chat", ai_req, token=cnt_tok)
        assert b_cai2.get("status") == 403
        ai_audits_after = poll_guard_audits(cnt_uid, scene="ai_chat", min_total=2)
        assert ai_audits_after["total"] == 2, f"expected 2 contest ai_chat audits after recovery: {ai_audits_after}"
        print(f"[PASS] Stage C.2: Contest ai_chat resumed Guard REJECT auditing (audits=2)")
        print("ALL DUAL-STACK INTEGRATION & FAULT DRILLS PASSED")
    finally:
        if guard_stopped:
            subprocess.run(["docker", "compose", "-f", GUARD_COMPOSE, "start", "guard-gateway"], check=False)
            try:
                wait_guard_ready()
            except Exception:
                pass
        if cid is not None:
            cleanup_sql = f"""
            DELETE FROM ai_contest_entry WHERE cid={cid};
            DELETE FROM judge WHERE uid IN ('{norm_uid}', '{cnt_uid}');
            DELETE FROM contest WHERE id={cid};
            DELETE FROM user_role WHERE uid IN ('{norm_uid}', '{cnt_uid}');
            DELETE FROM user_record WHERE uid IN ('{norm_uid}', '{cnt_uid}');
            DELETE FROM user_info WHERE uuid IN ('{norm_uid}', '{cnt_uid}');
            """
            try:
                mysql_exec(cleanup_sql)
            except Exception as e:
                print(f"[WARN] cleanup failed: {e}", file=sys.stderr)


if __name__ == "__main__":
    main()
