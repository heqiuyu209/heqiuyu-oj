package top.hcode.hoj.manager.oj.guard;

import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Data
@Component
public class AlgoYuGuardProperties {
    @Value("${hoj.guard.enabled:false}") private boolean enabled;
    @Value("${hoj.guard.base-url:http://guard-gateway:8080}") private String baseUrl;
    @Value("${hoj.guard.key-id:}") private String keyId;
    @Value("${hoj.guard.key-secret:}") private String keySecret;
    @Value("${hoj.guard.tenant-id:hoj-local}") private String tenantId;
    @Value("${hoj.guard.submit-timeout-ms:60}") private int submitTimeoutMs;
    @Value("${hoj.guard.ai-timeout-ms:80}") private int aiTimeoutMs;
}
