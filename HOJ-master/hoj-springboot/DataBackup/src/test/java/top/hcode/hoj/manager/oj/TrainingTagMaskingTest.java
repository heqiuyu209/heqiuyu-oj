package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.dao.training.TrainingEntityService;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.dao.training.impl.TrainingEntityServiceImpl;
import top.hcode.hoj.mapper.TrainingMapper;
import top.hcode.hoj.pojo.dto.TrainingListQuery;
import top.hcode.hoj.pojo.entity.problem.Tag;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.vo.ProblemVO;
import top.hcode.hoj.pojo.vo.TrainingVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.validator.TrainingValidator;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrainingTagMaskingTest {
    private final TrainingManager manager = new TrainingManager();
    private final TrainingEntityService trainingEntityService = mock(TrainingEntityService.class);
    private final TrainingProblemEntityService trainingProblemEntityService = mock(TrainingProblemEntityService.class);
    private final ProblemTagCatalog problemTagCatalog = mock(ProblemTagCatalog.class);
    private final TrainingValidator trainingValidator = mock(TrainingValidator.class);
    private final Subject subject = mock(Subject.class);
    private final AccountProfile profile = new AccountProfile();

    @BeforeEach
    void setUp() {
        profile.setUid("student-uid");
        profile.setUsername("student");
        when(subject.getPrincipal()).thenReturn(profile);
        ThreadContext.bind(subject);

        ReflectionTestUtils.setField(manager, "trainingEntityService", trainingEntityService);
        ReflectionTestUtils.setField(manager, "trainingProblemEntityService", trainingProblemEntityService);
        ReflectionTestUtils.setField(manager, "problemTagCatalog", problemTagCatalog);
        ReflectionTestUtils.setField(manager, "trainingValidator", trainingValidator);
    }

    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
    }

    @Test
    void trainingListClearsTagIdForNonAdmin() {
        TrainingListQuery query = new TrainingListQuery();
        query.setTagId(55L);
        when(trainingEntityService.getTrainingList(any(TrainingListQuery.class), eq("student-uid")))
                .thenReturn(new Page<TrainingVO>());

        manager.getTrainingList(query);

        ArgumentCaptor<TrainingListQuery> captor = ArgumentCaptor.forClass(TrainingListQuery.class);
        verify(trainingEntityService).getTrainingList(captor.capture(), eq("student-uid"));
        assertNull(captor.getValue().getTagId());
        verify(problemTagCatalog, never()).resolveFilterIds(any());
    }

    @Test
    void trainingListPreservesResolvedTagIdForAdmin() {
        when(subject.hasRole("admin")).thenReturn(true);
        when(problemTagCatalog.resolveFilterIds(Collections.singletonList(55L)))
                .thenReturn(Collections.singletonList(88L));
        TrainingListQuery query = new TrainingListQuery();
        query.setTagId(55L);
        when(trainingEntityService.getTrainingList(any(TrainingListQuery.class), eq("student-uid")))
                .thenReturn(new Page<TrainingVO>());

        manager.getTrainingList(query);

        ArgumentCaptor<TrainingListQuery> captor = ArgumentCaptor.forClass(TrainingListQuery.class);
        verify(trainingEntityService).getTrainingList(captor.capture(), eq("student-uid"));
        assertEquals(Long.valueOf(88L), captor.getValue().getTagId());
    }

    @Test
    void trainingProblemListMasksTagsForNonAdminAndPreservesForProblemAdmin() throws Exception {
        Training training = new Training().setId(1L).setStatus(true);
        when(trainingEntityService.getById(1L)).thenReturn(training);

        ProblemVO nonAdminProblem = new ProblemVO();
        nonAdminProblem.setPid(100L);
        nonAdminProblem.setTags(Collections.singletonList(new Tag().setId(1L).setName("math")));
        when(trainingProblemEntityService.getTrainingProblemList(1L))
                .thenReturn(Collections.singletonList(nonAdminProblem));

        List<ProblemVO> masked = manager.getTrainingProblemList(1L);
        assertEquals(1, masked.size());
        assertTrue(masked.get(0).getTags().isEmpty());

        ProblemVO adminProblem = new ProblemVO();
        adminProblem.setPid(100L);
        adminProblem.setTags(Collections.singletonList(new Tag().setId(1L).setName("math")));
        when(trainingProblemEntityService.getTrainingProblemList(1L))
                .thenReturn(Collections.singletonList(adminProblem));
        when(subject.hasRole("problem_admin")).thenReturn(true);

        List<ProblemVO> visible = manager.getTrainingProblemList(1L);
        assertEquals(1, visible.size());
        assertEquals(1, visible.get(0).getTags().size());
        assertEquals("math", visible.get(0).getTags().get(0).getName());
    }

    @Test
    void trainingEntityServiceReturnsEmptyAlgorithmTagsWithoutQueryingTagMapper() {
        TrainingEntityServiceImpl service = new TrainingEntityServiceImpl();
        TrainingMapper trainingMapper = mock(TrainingMapper.class);
        ReflectionTestUtils.setField(service, "trainingMapper", trainingMapper);
        ReflectionTestUtils.setField(service, "trainingProblemEntityService", trainingProblemEntityService);

        TrainingVO trainingVo = new TrainingVO();
        trainingVo.setId(7L);
        trainingVo.setAuth("Public");
        TrainingListQuery query = new TrainingListQuery();
        when(trainingMapper.getTrainingList(any(Page.class), eq(query)))
                .thenReturn(Collections.singletonList(trainingVo));

        IPage<TrainingVO> result = service.getTrainingList(query, null);

        assertEquals(1, result.getRecords().size());
        assertTrue(result.getRecords().get(0).getAlgorithmTags().isEmpty());
        verify(trainingMapper, never()).getTrainingAlgorithmTags(any(), any());
    }
}
