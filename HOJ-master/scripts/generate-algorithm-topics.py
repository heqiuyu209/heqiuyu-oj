"""Regenerate the versioned SQL catalogue from the authoritative algorithm-topics.json."""
from pathlib import Path
import json

root = Path(__file__).resolve().parents[1]
resource = root / "hoj-springboot/DataBackup/src/main/resources/algorithm-topics.json"
rows = json.loads(resource.read_text(encoding="utf-8"))
tag_names = json.loads(resource.with_name("problem-tag-aliases.json").read_text(encoding="utf-8"))
migration = root / "sqlAndsetting/algorithm-topics.sql"
sql = migration.read_text(encoding="utf-8")
start = sql.index("INSERT INTO algorithm_topic(code,name,group_code,group_name,sort_order) VALUES")
end = sql.index("ON DUPLICATE KEY UPDATE", start)
def quote(value):
    return "'" + str(value).replace("'", "''") + "'"
values = ",\n".join("(" + ",".join([quote(row["code"]), quote(row["name"]), quote(row["groupCode"]), quote(row["groupName"]), str(row["sortOrder"])]) + ")" for row in rows)
sql = sql[:start] + "INSERT INTO algorithm_topic(code,name,group_code,group_name,sort_order) VALUES\n" + values + "\n" + sql[end:]

groups = {row["groupName"] for row in rows}
aliases = {}
for row in tag_names:
    name, group = row["name"], row["group"]
    if group and group not in groups:
        raise ValueError(f"Unknown tag classification for {name}: {group}")
    for alias in [name, *row["aliases"]]:
        key = " ".join(alias.split()).casefold()
        if key in aliases and aliases[key][1:] != (name, group):
            raise ValueError(f"Ambiguous tag alias: {alias}")
        aliases.setdefault(key, (alias, name, group))

standard_names = [aliases.get(row["name"].casefold(), (None, row["name"], None))[1] for row in rows]
if len(set(standard_names)) != len(rows):
    raise ValueError("Two fixed catalogue topics resolve to the same problem tag.")

alias_start = "-- BEGIN GENERATED PROBLEM TAG ALIASES"
alias_end = "-- END GENERATED PROBLEM TAG ALIASES"
before, _, rest = sql.partition(alias_start)
_, marker_found, after = rest.partition(alias_end)
if not marker_found:
    raise ValueError("Missing problem-tag alias generation markers.")
alias_values = ",\n".join("(" + ",".join(map(quote, record)) + ")" for record in aliases.values())
sql = (before + alias_start + "\n"
       + "INSERT INTO problem_tag_name_alias(alias_name,tag_name,group_name) VALUES\n"
       + alias_values + "\n"
       + "ON DUPLICATE KEY UPDATE tag_name=VALUES(tag_name),group_name=VALUES(group_name);\n"
       + alias_end + after)
migration.write_text(sql, encoding="utf-8")
init = root / "sqlAndsetting/hoj.sql"
marker = "-- BEGIN GENERATED ALGORITHM TOPICS (scripts/generate-algorithm-topics.py)"
end_marker = "-- END GENERATED ALGORITHM TOPICS"
original, _, generated = init.read_text(encoding="utf-8").partition(marker)
_, found, suffix = generated.partition(end_marker)
init.write_text(original.rstrip() + "\n\n" + marker + "\n" + sql.rstrip() + "\n" + end_marker + (suffix if found else "\n"), encoding="utf-8")
print(f"Generated {len(rows)} topics and {len(aliases)} tag names for migration and fresh initialization.")
