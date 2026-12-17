package top.hcode.hoj.manager.oj.ai;

import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.controller.admin.KnowledgeVideoAdminController;
import top.hcode.hoj.pojo.dto.KnowledgeVideoDTO;
import top.hcode.hoj.shiro.AccountProfile;

import java.net.URI;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeVideoUrlFetcherTest {

    @Test
    void validatesSchemesPortsAndRejectsUnsafeUrls() {
        assertEquals("www.bilibili.com",
                KnowledgeVideoUrlFetcher.parseAndValidateUrl("https://www.bilibili.com/video/BV1xx411c7mD?p=2").getHost());
        assertEquals("cdn.example.com",
                KnowledgeVideoUrlFetcher.parseAndValidateUrl("http://cdn.example.com/lecture.mp4?token=abc").getHost());

        assertThrows(ObjectiveException.class, () -> KnowledgeVideoUrlFetcher.parseAndValidateUrl("file:///etc/passwd"));
        assertThrows(ObjectiveException.class, () -> KnowledgeVideoUrlFetcher.parseAndValidateUrl("http://localhost/test.mp4"));
        assertThrows(ObjectiveException.class, () -> KnowledgeVideoUrlFetcher.parseAndValidateUrl("http://a.localhost/test.mp4"));
        assertThrows(ObjectiveException.class, () -> KnowledgeVideoUrlFetcher.parseAndValidateUrl("http://user:pass@cdn.example.com/a.mp4"));
        assertThrows(ObjectiveException.class, () -> KnowledgeVideoUrlFetcher.parseAndValidateUrl("https://cdn.example.com:8080/a.mp4"));
        assertThrows(ObjectiveException.class, () -> KnowledgeVideoUrlFetcher.parseAndValidateUrl("http://[::1]/a.mp4"));
    }

    @Test
    void parsesBilibiliHostsPageNumbersAndSafeFileNames() {
        assertTrue(KnowledgeVideoUrlFetcher.isBilibiliVideoHost("www.bilibili.com"));
        assertTrue(KnowledgeVideoUrlFetcher.isBilibiliVideoHost("m.bilibili.com"));
        assertFalse(KnowledgeVideoUrlFetcher.isBilibiliVideoHost("evil-bilibili.com"));

        assertEquals(1, KnowledgeVideoUrlFetcher.extractPageNumber(null));
        assertEquals(1, KnowledgeVideoUrlFetcher.extractPageNumber("spm_id_from=333.999"));
        assertEquals(3, KnowledgeVideoUrlFetcher.extractPageNumber("spm_id_from=1&p=3&vd_source=abc"));
        assertEquals(1, KnowledgeVideoUrlFetcher.extractPageNumber("p=0"));

        assertEquals("dp_lecture.mp4",
                KnowledgeVideoUrlFetcher.inferFileName(URI.create("https://cdn.example.com/course/dp_lecture.mp4?sig=1"), ".mp4"));
        assertEquals("clip.webm",
                KnowledgeVideoUrlFetcher.inferFileName(URI.create("https://cdn.example.com/clip.webm"), ".mp4"));
        assertEquals("remote-video.mp4",
                KnowledgeVideoUrlFetcher.inferFileName(URI.create("https://cdn.example.com/"), ".mp4"));
        assertTrue(KnowledgeVideoUrlFetcher.sanitizeFileName("../bad/path\nname.mp4", ".mp4").endsWith(".mp4"));
        assertFalse(KnowledgeVideoUrlFetcher.sanitizeFileName("../bad/path\nname.mp4", ".mp4").contains("/"));
    }

    @Test
    void urlImportControllerEnforcesMethodLevelShiroRoles() {
        DefaultSecurityManager security = new DefaultSecurityManager(new AuthorizingRealm() {
            @Override
            protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                AccountProfile principal = (AccountProfile) principals.getPrimaryPrincipal();
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                if ("root".equals(principal.getUid()) || "admin".equals(principal.getUid())) {
                    info.addRole(principal.getUid());
                } else {
                    info.addRole("default_user");
                }
                return info;
            }
        });
        ThreadContext.bind(security);
        try {
            KnowledgeVideoImports imports = mock(KnowledgeVideoImports.class);
            KnowledgeVideoAdminController target = new KnowledgeVideoAdminController();
            ReflectionTestUtils.setField(target, "imports", imports);
            AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
            advisor.setSecurityManager(security);
            ProxyFactory factory = new ProxyFactory(target);
            factory.setProxyTargetClass(true);
            factory.addAdvisor(advisor);
            KnowledgeVideoAdminController proxy = (KnowledgeVideoAdminController) factory.getProxy();

            KnowledgeVideoDTO.UrlImport dto = new KnowledgeVideoDTO.UrlImport();
            dto.setUrl("https://www.bilibili.com/video/BV1xx411c7mD");

            assertThrows(UnauthenticatedException.class, () -> proxy.importFromUrl(dto));
            verifyNoInteractions(imports);

            bind(security, "student");
            assertThrows(UnauthorizedException.class, () -> proxy.importFromUrl(dto));
            verifyNoInteractions(imports);

            Map<String, Object> ok = Collections.singletonMap("id", "abc");
            when(imports.importFromUrl(dto)).thenReturn(ok);
            bind(security, "admin");
            CommonResult<Map<String, Object>> res = proxy.importFromUrl(dto);
            assertEquals(200, res.getStatus());
            assertEquals(ok, res.getData());
            verify(imports).importFromUrl(dto);
        } finally {
            ThreadContext.remove();
            security.destroy();
        }
    }

    private static void bind(DefaultSecurityManager security, String uid) {
        AccountProfile profile = new AccountProfile();
        profile.setUid(uid);
        Subject subject = new Subject.Builder(security)
                .principals(new SimplePrincipalCollection(profile, "test"))
                .authenticated(true)
                .buildSubject();
        ThreadContext.bind(subject);
    }
}
