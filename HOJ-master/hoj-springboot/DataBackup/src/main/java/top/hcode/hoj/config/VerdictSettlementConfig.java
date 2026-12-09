package top.hcode.hoj.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import top.hcode.hoj.verdict.VerdictSettlement;

/**
 * 裁决结算核心在业务侧只装配一份，保证人工改判与后续入口共用同一事务管理器与数据源。
 */
@Configuration
public class VerdictSettlementConfig {

    @Bean
    public VerdictSettlement verdictSettlement(JdbcTemplate jdbcTemplate,
                                               PlatformTransactionManager transactionManager) {
        return new VerdictSettlement(jdbcTemplate, transactionManager);
    }
}
