package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.manager.oj.JudgeManager;
import top.hcode.hoj.manager.oj.ProblemManager;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.vo.ProblemInfoVO;
import top.hcode.hoj.validator.GroupValidator;

import java.util.Collections;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiTutoringScopeAndLanguageTest {

    @Test
    void normalizesRemoteLanguagesAndRejectsUnsupportedOnes() throws Exception {
        assertEquals("C++ 17 With O2", JudgeManager.normalizeAiTestLanguage("C++ 17 With O2"));
        assertEquals("C++ 17 With O2", JudgeManager.normalizeAiTestLanguage("GNU G++17 7.3.0"));
        assertEquals("C++ 20 With O2", JudgeManager.normalizeAiTestLanguage("GNU G++20 11.2.0 (64 bit, winlibs)"));
        assertEquals("C++ 20 With O2", JudgeManager.normalizeAiTestLanguage("GNU G++23 14.2 (64 bit)"));
        assertEquals("C++ With O2", JudgeManager.normalizeAiTestLanguage("GNU G++14 6.4.0"));
        assertEquals("C With O2", JudgeManager.normalizeAiTestLanguage("GNU GCC C11 5.1.0"));
        assertEquals("PyPy3", JudgeManager.normalizeAiTestLanguage("PyPy 3-64"));
        assertEquals("Python3", JudgeManager.normalizeAiTestLanguage("Python 3.9.1"));
        assertEquals("Java", JudgeManager.normalizeAiTestLanguage("Java 17 64bit"));
        assertEquals("Golang", JudgeManager.normalizeAiTestLanguage("Go 1.19.5"));
        assertEquals("Rust", JudgeManager.normalizeAiTestLanguage("Rust 1.75.0"));
        assertEquals("JavaScript Node", JudgeManager.normalizeAiTestLanguage("Node.js 18.12"));

        assertThrows(StatusFailException.class, () -> JudgeManager.normalizeAiTestLanguage("Kotlin 1.9"));
        assertThrows(StatusFailException.class, () -> JudgeManager.normalizeAiTestLanguage("Haskell GHC 8.10"));
    }

    @Test
    void teachingAllowsRemoteAndAuthorizedGroupProblemsButBlocksContestAndOutsider() throws Exception {
        AiProblemContextManager manager = new AiProblemContextManager();
        ProblemManager problems = mock(ProblemManager.class);
        AiAccessGuard access = mock(AiAccessGuard.class);
        GroupValidator groupValidator = mock(GroupValidator.class);
        ReflectionTestUtils.setField(manager, "problems", problems);
        ReflectionTestUtils.setField(manager, "access", access);
        ReflectionTestUtils.setField(manager, "groupValidator", groupValidator);
        ReflectionTestUtils.setField(manager, "json", new ObjectMapper());

        // 1. Remote CF public practice problem is allowed
        Problem cf = new Problem().setId(50L).setProblemId("CF-1900A").setTitle("Cover in Water")
                .setAuth(1).setIsRemote(true).setDescription("desc").setExamples("<input>1</input><output>1</output>");
        when(problems.getProblemInfo("CF-1900A", null)).thenReturn(new ProblemInfoVO(cf, Collections.emptyList(), Collections.emptyList(), null, new HashMap<>()));

        AiDTO.ProblemReference cfRef = new AiDTO.ProblemReference();
        cfRef.setKind("PROGRAMMING");
        cfRef.setProblemId("CF-1900A");
        AiProblemContextManager.Context cfCtx = manager.teaching("stu-1", cfRef);
        assertEquals(Long.valueOf(50L), cfCtx.problemId);
        assertTrue(cfCtx.teaching);

        // 2. Group practice problem is allowed for group member
        Problem grp = new Problem().setId(60L).setProblemId("G1001").setTitle("Group DP")
                .setAuth(1).setIsGroup(true).setGid(7L).setDescription("dp");
        when(problems.getProblemInfo("G1001", 7L)).thenReturn(new ProblemInfoVO(grp, Collections.emptyList(), Collections.emptyList(), null, new HashMap<>()));

        AiDTO.ProblemReference grpRef = new AiDTO.ProblemReference();
        grpRef.setKind("PROGRAMMING");
        grpRef.setProblemId("G1001");
        grpRef.setGroupId(7L);
        AiProblemContextManager.Context grpCtx = manager.teaching("stu-1", grpRef);
        assertEquals(Long.valueOf(60L), grpCtx.problemId);

        // 3. Mismatched groupId is rejected
        when(problems.getProblemInfo("G1001", 9L)).thenReturn(new ProblemInfoVO(grp, Collections.emptyList(), Collections.emptyList(), null, new HashMap<>()));
        AiDTO.ProblemReference wrongGrp = new AiDTO.ProblemReference();
        wrongGrp.setKind("PROGRAMMING");
        wrongGrp.setProblemId("G1001");
        wrongGrp.setGroupId(9L);
        ObjectiveException wrongGrpEx = assertThrows(ObjectiveException.class, () -> manager.teaching("stu-1", wrongGrp));
        assertEquals(403, wrongGrpEx.getStatus());

        // 4. Contest problem reference is still blocked in teaching()
        AiDTO.ProblemReference contestRef = new AiDTO.ProblemReference();
        contestRef.setKind("PROGRAMMING");
        contestRef.setProblemId("A");
        contestRef.setContestId(100L);
        ObjectiveException contestEx = assertThrows(ObjectiveException.class, () -> manager.teaching("stu-1", contestRef));
        assertEquals(400, contestEx.getStatus());
    }
}
