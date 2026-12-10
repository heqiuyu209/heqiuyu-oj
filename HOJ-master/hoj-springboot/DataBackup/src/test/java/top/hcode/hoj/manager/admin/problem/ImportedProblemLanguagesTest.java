package top.hcode.hoj.manager.admin.problem;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.manager.oj.CommonManager;
import top.hcode.hoj.pojo.dto.ProblemDTO;
import top.hcode.hoj.pojo.entity.problem.Language;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ImportedProblemLanguagesTest {
    @Test void oldEditorNameOnlyPayloadKeepsBoundIdsAndRejectsUnknownNames() throws Exception {
        AdminProblemManager editor = new AdminProblemManager();
        CommonManager catalogue = mock(CommonManager.class);
        ReflectionTestUtils.setField(editor, "commonManager", catalogue);
        when(catalogue.getProblemLanguages(1408L)).thenReturn(Collections.singletonList(new Language().setName("C").setId(4L)));
        Language selected = new Language().setName("C");
        ProblemDTO dto = new ProblemDTO().setLanguages(Collections.singletonList(selected));
        editor.validateLanguages(dto,1408L);
        assertEquals(Long.valueOf(4), selected.getId());
        assertThrows(StatusFailException.class, () -> editor.validateLanguages(new ProblemDTO().setLanguages(Collections.singletonList(new Language().setName("removed"))),1408L));
    }
}
