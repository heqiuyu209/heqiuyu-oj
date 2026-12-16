package top.hcode.hoj.judge.learning;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_ACCEPTED;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_RUNTIME_ERROR;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_TIME_LIMIT_EXCEEDED;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_WRONG_ANSWER;

class CppCodeHabitInspectorTest {

    @Test
    void detectsLocalStackLargeArrayAndIgnoresStaticOrComments() {
        String badCode = "#include <iostream>\n"
                + "const int N = 100005;\n"
                + "int main() {\n"
                + "  int a[N];\n"
                + "  return 0;\n"
                + "}\n";
        CppCodeHabitInspector.Inspection bad = CppCodeHabitInspector.inspectSubmission(
                "C++", badCode, STATUS_RUNTIME_ERROR.getStatus(), "");
        assertEquals(1, bad.violations.size());
        assertEquals(CppCodeHabitInspector.HABIT_STACK_LARGE_ARRAY, bad.violations.get(0).habitKey);

        String safeStaticAndComment = "#include <iostream>\n"
                + "int g[200000];\n"
                + "int main() {\n"
                + "  // int fake[500000];\n"
                + "  static int s[200000];\n"
                + "  return 0;\n"
                + "}\n";
        CppCodeHabitInspector.Inspection safe = CppCodeHabitInspector.inspectSubmission(
                "C++", safeStaticAndComment, STATUS_ACCEPTED.getStatus(), "");
        assertTrue(safe.violations.isEmpty());
        assertTrue(safe.positiveHabitKeys.contains(CppCodeHabitInspector.HABIT_STACK_LARGE_ARRAY));
    }

    @Test
    void detectsUnsyncedCinOnlyOnTleAndPositiveOnFastIoAc() {
        String slowCin = "#include <iostream>\nusing namespace std;\nint main(){ int x; cin >> x; cout << x; }\n";
        CppCodeHabitInspector.Inspection onAc = CppCodeHabitInspector.inspectSubmission(
                "C++", slowCin, STATUS_ACCEPTED.getStatus(), "");
        assertTrue(onAc.violations.isEmpty());

        CppCodeHabitInspector.Inspection onTle = CppCodeHabitInspector.inspectSubmission(
                "C++", slowCin, STATUS_TIME_LIMIT_EXCEEDED.getStatus(), "");
        assertEquals(1, onTle.violations.size());
        assertEquals(CppCodeHabitInspector.HABIT_CIN_UNSYNCED, onTle.violations.get(0).habitKey);

        String fastCin = "#include <iostream>\nusing namespace std;\nint main(){ ios::sync_with_stdio(false); cin.tie(0); int x; cin >> x; }\n";
        CppCodeHabitInspector.Inspection pass = CppCodeHabitInspector.inspectSubmission(
                "C++", fastCin, STATUS_ACCEPTED.getStatus(), "");
        assertTrue(pass.positiveHabitKeys.contains(CppCodeHabitInspector.HABIT_CIN_UNSYNCED));
    }

    @Test
    void detectsLoopLargeMemsetAndIntOverflowRisk() {
        String loopMemset = "#include <cstring>\nint dp[100000];\nint main(){\n  int T=10;\n  while(T--){\n    memset(dp, 0, sizeof(dp));\n  }\n}\n";
        CppCodeHabitInspector.Inspection tle = CppCodeHabitInspector.inspectSubmission(
                "C++", loopMemset, STATUS_TIME_LIMIT_EXCEEDED.getStatus(), "");
        assertTrue(tle.violations.stream().anyMatch(h -> CppCodeHabitInspector.HABIT_LOOP_LARGE_MEMSET.equals(h.habitKey)));

        String intOnly = "#include <cstdio>\nint main(){ int a, b; scanf(\"%d%d\", &a, &b); printf(\"%d\", a * b); }\n";
        CppCodeHabitInspector.Inspection waBig = CppCodeHabitInspector.inspectSubmission(
                "C++", intOnly, STATUS_WRONG_ANSWER.getStatus(), "Constraints: 1 <= a, b <= 10^9");
        assertTrue(waBig.violations.stream().anyMatch(h -> CppCodeHabitInspector.HABIT_INT_OVERFLOW.equals(h.habitKey)));

        CppCodeHabitInspector.Inspection waSmall = CppCodeHabitInspector.inspectSubmission(
                "C++", intOnly, STATUS_WRONG_ANSWER.getStatus(), "Constraints: 1 <= a, b <= 100");
        assertTrue(waSmall.violations.isEmpty());
    }

    @Test
    void inspectsLiveEditorCodeWithoutVerdict() {
        String editorCode = "int main() {\n  long long f[50000];\n  return 0;\n}\n";
        List<CppCodeHabitInspector.Hit> hits = CppCodeHabitInspector.inspectLiveEditorCode("C++17", editorCode, "");
        assertFalse(hits.isEmpty());
        assertEquals(CppCodeHabitInspector.HABIT_STACK_LARGE_ARRAY, hits.get(0).habitKey);
    }
}
