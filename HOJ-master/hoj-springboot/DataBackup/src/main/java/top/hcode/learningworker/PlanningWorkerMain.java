package top.hcode.learningworker;

import com.alibaba.druid.pool.DruidDataSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.*;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import top.hcode.hoj.manager.oj.ai.*;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningCandidateVisibility;
import top.hcode.hoj.manager.oj.ProblemTagCatalog;
import javax.sql.DataSource;

/** A minimal, non-web Spring context without Nacos, judging, MVC or RAG ingestion jobs. */
@Configuration
@EnableTransactionManagement
@Import({AiAccessGuard.class,AiEndpointPolicy.class,AiProviderClient.class,AiSecretStore.class,
        PlanningData.class,PlanningPreferences.class,PlanningRunStore.class,PlanningWorker.class,AiChatPlans.class,AiDiagramResults.class,
        AlgorithmCatalog.class,ProblemTagCatalog.class,LearningCandidateVisibility.class})
public class PlanningWorkerMain {
    public static void start() {
        AnnotationConfigApplicationContext ctx=new AnnotationConfigApplicationContext(PlanningWorkerMain.class);
        ctx.registerShutdownHook();
        ctx.getBean(PlanningWorker.class).start();
    }
    private String env(String name,String fallback) { return System.getenv().getOrDefault(name,fallback); }
    @Bean public ObjectMapper objectMapper() { return new ObjectMapper(); }
    @Bean(destroyMethod="close") public DruidDataSource dataSource() {
        DruidDataSource db=new DruidDataSource();
        db.setUrl("jdbc:mysql://"+env("MYSQL_HOST","hoj-mysql")+":"+env("MYSQL_PORT","3306")+"/"+env("MYSQL_DATABASE_NAME","hoj")+"?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai");
        db.setUsername(env("MYSQL_USERNAME","root")); db.setPassword(System.getenv("MYSQL_ROOT_PASSWORD"));
        db.setMaxActive(8); db.setMaxWait(1500);
        return db;
    }
    @Bean public DataSourceTransactionManager transactionManager(DataSource db) { return new DataSourceTransactionManager(db); }
    @Bean public JdbcTemplate jdbcTemplate(DataSource db) { return new JdbcTemplate(db); }
    @Bean public JedisConnectionFactory connectionFactory() {
        RedisStandaloneConfiguration conf=new RedisStandaloneConfiguration(env("REDIS_HOST","hoj-redis"),Integer.parseInt(env("REDIS_PORT","6379")));
        String password=System.getenv("REDIS_PASSWORD");
        if(password!=null&&!password.isEmpty()) conf.setPassword(password);
        return new JedisConnectionFactory(conf);
    }
    @Bean public StringRedisTemplate redis(JedisConnectionFactory factory) { return new StringRedisTemplate(factory); }
}
