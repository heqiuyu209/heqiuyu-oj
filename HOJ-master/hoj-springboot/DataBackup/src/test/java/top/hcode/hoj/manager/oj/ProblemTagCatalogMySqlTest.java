package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.pojo.entity.problem.Tag;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "HOJ_TAG_CATALOG_MYSQL_PORT", matches = "[1-9][0-9]{0,4}")
class ProblemTagCatalogMySqlTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private ProblemTagCatalog catalog;

    @BeforeEach
    void connectToFixtureDatabase() {
        String url = "jdbc:mysql://127.0.0.1:" + System.getenv("HOJ_TAG_CATALOG_MYSQL_PORT")
                + "/hoj_tag_catalog_it?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true";
        DriverManagerDataSource database = new DriverManagerDataSource(url, "root",
                System.getenv("HOJ_TAG_CATALOG_MYSQL_PASSWORD"));
        jdbc = new JdbcTemplate(database);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(database));
        catalog = new ProblemTagCatalog(jdbc);
    }

    @Test
    void bilingualNamesAndLegacyIdsResolveToTheSamePublicTag() {
        Long binarySearch = jdbc.queryForObject("SELECT problem_tag_id FROM algorithm_topic WHERE code='basics.binary-search'", Long.class);
        long oldId = 9000000000000000000L;
        jdbc.update("INSERT INTO problem_tag_redirect(old_tid,tag_id) VALUES(?,?) ON DUPLICATE KEY UPDATE tag_id=VALUES(tag_id)",
                oldId, binarySearch);
        assertEquals(Collections.singleton(binarySearch), catalog.resolveProblemTags(
                Arrays.asList(new Tag().setName("  BINARY   SEARCH "), new Tag().setName("二分查找"),
                        new Tag().setId(oldId)), "CF"));
        assertEquals(Collections.singletonList(binarySearch), catalog.resolveFilterIds(Arrays.asList(oldId, binarySearch)));

        Tag tag = new Tag().setId(binarySearch).setName("二分");
        catalog.addSearchMetadata(Collections.singletonList(tag));
        assertTrue(tag.getAliases().contains("二分查找"));
        assertTrue(tag.getLegacyIds().contains(oldId));

        Set<Long> algorithms = catalog.resolveProblemTags(
                Arrays.asList(new Tag().setName("最短路"), new Tag().setName("Dijkstra")), "CF");
        assertEquals(2, algorithms.size());
        assertNotEquals(algorithms.iterator().next(), jdbc.queryForObject(
                "SELECT id FROM tag WHERE public_name='Dijkstra 算法'", Long.class));
    }

    @Test
    void concurrentImportsReuseOneUnmappedPublicName() throws Exception {
        assertEquals("REPEATABLE-READ", jdbc.queryForObject("SELECT @@transaction_isolation", String.class));
        String name = "fixture-" + UUID.randomUUID();
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Set<Long>> local = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return transactions.execute(status -> catalog.resolveProblemTags(
                        Collections.singletonList(new Tag().setName(name)), "ME"));
            });
            Future<Set<Long>> remote = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return transactions.execute(status -> catalog.resolveProblemTags(
                        Collections.singletonList(new Tag().setName(" " + name.toUpperCase(Locale.ROOT))), "AC"));
            });
            assertEquals(local.get(10, TimeUnit.SECONDS), remote.get(10, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM tag WHERE public_name=?", Integer.class, name));
        } finally {
            executor.shutdownNow();
        }
    }
}
