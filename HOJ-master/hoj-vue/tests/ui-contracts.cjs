const assert = require("assert").strict;
const fs = require("fs");
const path = require("path");

(async () => {
  const source = fs.readFileSync(
    path.join(__dirname, "../src/common/learning.js"),
    "utf8"
  );
  const { finiteRating, cfRating, taskRating, problemSource, safeSourceUrl, draftKey } =
    await import(
      "data:text/javascript;base64," + Buffer.from(source).toString("base64")
    );
  assert.equal(finiteRating(null), null);
  assert.equal(finiteRating(""), null);
  assert.equal(finiteRating("1500"), null);
  assert.equal(finiteRating(NaN), null);
  assert.equal(finiteRating(0), 0);
  assert.equal(taskRating({ rating: 1200, difficulty: 1 }), 1200);
  assert.equal(taskRating({ rating: 0 }), 0);
  assert.equal(taskRating({ difficulty: 2 }), null);
  assert.equal(taskRating({ rating: null, sourcePlatform: 'CF', sourceRating: 1600 }), 1600);
  assert.equal(cfRating({ difficulty: 3, ioScore: 100 }), null);
  assert.equal(
    cfRating({ sourcePlatform: "NowCoder", sourceRating: 1800 }),
    null
  );
  assert.equal(cfRating({ sourcePlatform: "CF", sourceRating: 1200 }), 1200);
  assert.equal(
    cfRating({ sourcePlatform: "QOJ", cfRating: 1700, sourceRating: 4 }),
    1700
  );
  assert.equal(
    problemSource({ isRemote: true, problemId: "CF-4A" }),
    "Codeforces"
  );
  assert.equal(problemSource({ pid: 1, problemId: "CF-4A" }), "Codeforces");
  assert.equal(problemSource({ pid: 2, problemId: "QOJ-123" }), "QOJ");
  assert.equal(
    problemSource({ isRemote: false, problemId: "CF-LOCAL" }),
    "本校题库"
  );
  assert.equal(
    problemSource({ isRemote: false, problemId: "1000" }),
    "本校题库"
  );
  assert.equal(safeSourceUrl("javascript:alert(1)"), "");
  assert.equal(safeSourceUrl("data:text/html,<script>alert(1)</script>"), "");
  assert.equal(
    safeSourceUrl("https://codeforces.com/problemset/problem/4/A"),
    "https://codeforces.com/problemset/problem/4/A"
  );
  const base = { problemID: "P1", trainingID: "1", groupID: "2" };
  const key = draftKey("alice", base, "C++ 17");
  assert.notEqual(key, draftKey("bob", base, "C++ 17"));
  assert.notEqual(
    key,
    draftKey("alice", { ...base, contestID: "1" }, "C++ 17")
  );
  assert.notEqual(
    key,
    draftKey("alice", { ...base, trainingID: "2" }, "C++ 17")
  );
  assert.notEqual(key, draftKey("alice", { ...base, groupID: "3" }, "C++ 17"));
  assert.notEqual(key, draftKey("alice", base, "Python3"));
  const diagramSource = fs.readFileSync(path.join(__dirname, "../src/common/noteDiagrams.js"), "utf8");
  const { noteDiagramLink, noteDiagramReferences, noteDiagramInsertion, readNoteDocument } =
    await import("data:text/javascript;base64," + Buffer.from(diagramSource).toString("base64"));
  const diagramId = "b".repeat(32);
  const marker = noteDiagramLink(diagramId);
  assert.equal(noteDiagramInsertion("开头\n结尾\n", 0, diagramId), "开头\n\n" + marker + "\n\n结尾\n");
  assert.equal(noteDiagramInsertion("", null, diagramId), marker);
  assert.deepEqual(noteDiagramReferences("~~~md\n" + marker + "\n~~~\n" + marker), [{ line: 3, id: diagramId }]);
  assert.deepEqual(noteDiagramReferences("    " + marker), []);
  assert.throws(() => noteDiagramInsertion("~~~js\nconst x = 1;\n~~~", 1, diagramId), /代码块外/);
  assert.equal(readNoteDocument("旧版笔记").notes, "旧版笔记");
  assert.deepEqual(readNoteDocument({ notes: "原文", diagrams: [null] }).diagrams, []);
  console.log(
    "UI contracts: 33 assertions passed (ratings, sources, safe links, draft isolation, note placement and Markdown literals)."
  );
})().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
