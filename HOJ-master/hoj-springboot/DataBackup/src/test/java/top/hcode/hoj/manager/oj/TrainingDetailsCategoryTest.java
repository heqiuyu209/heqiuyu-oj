package top.hcode.hoj.manager.oj;

import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.training.TrainingCategoryEntityService;
import top.hcode.hoj.dao.training.TrainingEntityService;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.entity.training.TrainingCategory;
import top.hcode.hoj.pojo.vo.TrainingVO;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TrainingDetailsCategoryTest {
    private final TrainingManager manager = new TrainingManager();
    private final TrainingCategoryEntityService categories = mock(TrainingCategoryEntityService.class);

    @BeforeEach
    void setUp() {
        TrainingEntityService trainings = mock(TrainingEntityService.class);
        TrainingProblemEntityService problems = mock(TrainingProblemEntityService.class);
        when(trainings.getById(1L)).thenReturn(new Training().setId(1L).setStatus(true).setIsGroup(false));
        when(problems.getTrainingProblemIdList(1L)).thenReturn(Arrays.asList(20L, 30L));
        ReflectionTestUtils.setField(manager, "trainingEntityService", trainings);
        ReflectionTestUtils.setField(manager, "trainingCategoryEntityService", categories);
        ReflectionTestUtils.setField(manager, "trainingProblemEntityService", problems);
        ThreadContext.bind(mock(Subject.class));
    }

    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
    }

    @Test
    void trainingStillHasDetailsAfterCategoryMappingIsRemoved() throws Exception {
        TrainingVO details = manager.getTraining(1L);

        assertEquals(Long.valueOf(1), details.getId());
        assertEquals(Integer.valueOf(2), details.getProblemCount());
        assertNull(details.getCategoryName());
        assertNull(details.getCategoryColor());
    }

    @Test
    void existingCategoryNameAndColorArePreserved() throws Exception {
        when(categories.getTrainingCategoryByTrainingId(1L)).thenReturn(
                new TrainingCategory().setName("基础算法").setColor("#345678"));

        TrainingVO details = manager.getTraining(1L);

        assertEquals("基础算法", details.getCategoryName());
        assertEquals("#345678", details.getCategoryColor());
    }
}
