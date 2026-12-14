package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.annotation.PreDestroy;

/** Registered only by the standalone worker application. */
public class PlanningWorker {
    @Autowired private PlanningRunStore store;
    @Autowired private AiProviderClient provider;
    @Autowired private AiSecretStore keys;
    private final ScheduledExecutorService pulse=Executors.newScheduledThreadPool(2);
    private final ExecutorService consumers=Executors.newFixedThreadPool(4);
    private volatile boolean stopped;

    public void start() {
        for(int i=0;i<4;i++) consumers.submit(this::consume);
    }
    private void consume() {
        while(!stopped && !Thread.currentThread().isInterrupted()) {
            try {
                String id=store.next();
                if(id!=null) { execute(id); continue; }
                Thread.sleep(180);
            } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            catch(RuntimeException e) {
                try { Thread.sleep(750); } catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
        }
    }
    void execute(String id) {
        String token=PlanningData.id();
        Map<String,Object> run=store.claim(id,token);
        if(run==null) {
            if(!PlanningRunStore.active(store.row(id,false))) store.ack(id);
            return;
        }
        AtomicReference<Runnable> abort=new AtomicReference<>();
        ScheduledFuture<?> lease=pulse.scheduleAtFixedRate(()->{
            try {
                if(!store.heartbeat(id,token)) throw new IllegalStateException();
                store.authorize(run);
            } catch(RuntimeException stopped) { Runnable cancel=abort.get(); if(cancel!=null) cancel.run(); }
        },5,5,TimeUnit.SECONDS);
        try {
            String uid=(String)run.get("uid");
            store.authorize(run);
            Map<String,Object> settings=store.model(uid,(String)run.get("model_fingerprint"));
            String base=(String)settings.get("base_url"), model=(String)settings.get("model");
            String owner = settings.get("secret_owner") instanceof String && !((String)settings.get("secret_owner")).isEmpty()
                    ? (String)settings.get("secret_owner") : uid;
            String key=keys.decrypt(owner,base,model,(String)settings.get("key_ciphertext"));
            java.util.function.Consumer<Runnable> beforeSend=cancel->{
                abort.set(cancel);
                store.sending(id,token);
            };
            String utterance=(String)run.get("utterance");long deadline=PlanningData.millis(run.get("deadline_ms"));
            AiProviderClient.Completion reply;
            if (PlanningRunStore.isChatAction(run)) {
                Map<String,Object> payload=store.data.decode(utterance);
                List<Map<String,String>> turns=store.data.json.convertValue(payload.get("messages"),
                        new TypeReference<List<Map<String,String>>>(){});
                String operation=(String)payload.get("operation");
                if (PlanningRunStore.isPomodoro(run))
                    reply=provider.pomodoro(base,model,key,turns,operation,deadline,beforeSend);
                else if (PlanningRunStore.isTrainingList(run))
                    reply=provider.trainingList(base,model,key,turns,PlanningRunStore.offer(payload),deadline,beforeSend);
                else if (PlanningRunStore.isStudyPlan(run))
                    reply=provider.studyPlan(base,model,key,turns,operation,payload.get("limits"),payload.get("previous"),deadline,beforeSend);
                else if (PlanningRunStore.isDiagram(run))
                    reply=provider.diagram(base,model,key,turns,store.data.json.valueToTree(payload.get("source")),deadline,beforeSend);
                else reply=provider.todo(base,model,key,turns,operation,payload.get("recentId")!=null,deadline,beforeSend);
            } else {
                reply=run.get("preference_id")==null ? provider.planning(base,model,key,utterance,deadline,beforeSend)
                        : provider.planning(base,model,key,utterance,deadline,beforeSend,true);
            }
            store.ready(id,token,reply);
        } catch(AiProviderClient.PlanningReplyException e) {
            store.recordUsage(id,token,e.usage);
            store.failed(id,token,e);
        } catch(Exception e) { store.failed(id,token,e); }
        finally { lease.cancel(false); }
    }
    @PreDestroy public void stop() {
        stopped=true; consumers.shutdownNow(); pulse.shutdownNow();
    }
}
