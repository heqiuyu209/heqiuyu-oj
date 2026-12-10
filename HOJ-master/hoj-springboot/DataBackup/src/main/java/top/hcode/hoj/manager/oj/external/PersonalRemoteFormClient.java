package top.hcode.hoj.manager.oj.external;

import org.apache.http.client.methods.HttpRequestBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.remote.*;
import java.util.Map;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class PersonalRemoteFormClient {
    private static final Logger LOG = LoggerFactory.getLogger(PersonalRemoteFormClient.class);

    @Autowired private RemoteCredentialManager credentials;
    @Autowired private StringRedisTemplate redis;
    public static final class Prepared {
        public final Map<String,String> languages,sourceContext;
        public Prepared(Map<String,String> languages,Map<String,String> sourceContext){this.languages=Collections.unmodifiableMap(new LinkedHashMap<>(languages));this.sourceContext=Collections.unmodifiableMap(new LinkedHashMap<>(sourceContext));}
    }

    public Map<String,String> languages(long id, String uid, long version, String handle, RemoteProblemRef ref) {
        return preparation(id,uid,version,handle,ref).languages;
    }
    public Prepared preparation(long id,String uid,long version,String handle,RemoteProblemRef ref){
        RemoteSession session=credentials.sessionForDispatch(id,uid,version);
        AtomicReference<RemoteSession> current=new AtomicReference<>(session);
        AtomicBoolean firstRequest=new AtomicBoolean(true);
        try(PersonalRemoteTransport http=openTransport(ref.platform,session,()->{
            String cooldownKey=firstRequest.getAndSet(false)?"external:personal-options:"+id:null;
            RemoteReadRateGate.acquire(redis,sourceKey(ref.platform),cooldownKey,"语言读取较频繁，请稍后重试");
            RemoteSession latest=credentials.sessionForDispatch(id,uid,version);
            if(!latest.cookieHeader().equals(current.get().cookieHeader()))throw new ObjectiveException(409,"会话已更新，请重新读取语言");
        })) {
            http.onSessionUpdate(updated->{credentials.rotateSession(id,uid,version,current.get(),updated);current.set(updated);});
            PersonalRemoteSource.Form form=new PersonalRemoteSource(ref,handle,http).form();
            if("CODEFORCES".equals(ref.platform)) LOG.info("Codeforces language form parsed: languages={} multipart={}",form.languages().size(),form.usesMultipart());
            return new Prepared(form.languages(),form.sourceContext());
        } catch(RemoteSourceFailure e) {
            if("CODEFORCES".equals(ref.platform)) LOG.warn("Codeforces language form failed: reason={} formIssue={}",e.kind,e.formIssue);
            if(e.kind==RemoteSourceFailure.Kind.BROWSER_VERIFICATION_REQUIRED)throw new ObjectiveException(409,"Codeforces 提交页要求在源站浏览器完成验证，请在源站提交");
            if(e.kind==RemoteSourceFailure.Kind.AUTH_REQUIRED)throw new ObjectiveException(409,"源站会话已失效或身份不符，请重新登录并授权");
            if(e.kind==RemoteSourceFailure.Kind.CHALLENGE)throw new ObjectiveException(503,"源站要求登录验证，请先在源站完成验证，再更新会话授权");
            if(e.kind==RemoteSourceFailure.Kind.FORMAT_CHANGED)throw new ObjectiveException(502,"无法识别源站提交页面，请联系管理员检查");
            if(e.kind==RemoteSourceFailure.Kind.LANGUAGE_CHANGED)throw new ObjectiveException(503,"源站没有返回可用的提交语言");
            throw new ObjectiveException(503,"暂时无法读取源站语言，请稍后重试");
        }
    }

    private String sourceKey(String platform) {
        if ("CODEFORCES".equals(platform)) return RemoteReadRateGate.SHARED_SYNC_KEY;
        return "NOWCODER".equals(platform) ? "external:nowcoder:public-http" : "external:at:personal-http";
    }

    private PersonalRemoteTransport openTransport(String platform, RemoteSession session, Runnable beforeRequest) {
        if (!"CODEFORCES".equals(platform)) return new PersonalRemoteTransport(platform, session, beforeRequest);
        return new PersonalRemoteTransport(platform, session, beforeRequest) {
            @Override protected Reply exchange(HttpRequestBase request, Runnable beginPost) {
                Reply reply = super.exchange(request, beginPost);
                LOG.info("Codeforces language form response: httpStatus={}", reply.status);
                if (reply.status == 429) throw new ObjectiveException(503, "Codeforces 暂时限制了访问，请稍后再读取语言");
                if (reply.status == 403) throw new ObjectiveException(503, "Codeforces 拒绝了 HOJ 访问提交页（HTTP 403）");
                return reply;
            }
        };
    }
}
