package top.hcode.hoj.remote;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import top.hcode.hoj.utils.RemoteCredentialCipher;

import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One durable task step. No state after beginPost can reach the source-code POST again. */
public final class PersonalRemoteTaskRunner {
    private static final Logger LOG = LoggerFactory.getLogger(PersonalRemoteTaskRunner.class);
    private static final Pattern CODEFORCES_FLASH = Pattern.compile(
            "Codeforces\\.showMessage\\(\"([^\"\\r\\n]{1,500})\"\\);\\s*Codeforces\\.reformatTimes\\(\\);");
    public interface TransportFactory {
        PersonalRemoteTransport open(String platform, RemoteSession session, Runnable beforeRequest);
    }
    public interface ResultWriter {
        /** Called inside the journal transaction; source result is null for a pre-POST stop. */
        void apply(long submitId, PersonalRemoteSource.Candidate result, int stoppedStatus);
    }

    private final JdbcTemplate jdbc;
    private final PersonalRemoteTaskStore store;
    private final RemoteCredentialCipher cipher;
    private final TransportFactory transports;
    private final Consumer<String> rateGate;
    private final ResultWriter results;

    public PersonalRemoteTaskRunner(JdbcTemplate jdbc, PersonalRemoteTaskStore store,
                                    RemoteCredentialCipher cipher, TransportFactory transports,
                                    Consumer<String> rateGate, ResultWriter results) {
        this.jdbc = jdbc;
        this.store = store;
        this.cipher = cipher;
        this.transports = transports;
        this.rateGate = rateGate;
        this.results = results;
    }

    /** Returns false only when no due task exists. All network requests are outside DB transactions. */
    public boolean runOne(String platform) {
        Map<String, Object> task = store.claim(platform);
        if (task == null) return false;
        long id = number(task.get("submit_id"));
        String token = (String) task.get("lease_token");
        try {
            if (!store.authorize(id, token)) return true;
            RemoteProblemRef ref = new RemoteProblemRef((String) task.get("remote_problem"), (String) task.get("source_contest"));
            Map<String, Object> judge = jdbc.queryForMap("SELECT language,code FROM judge WHERE submit_id=? AND uid=?", id, task.get("owner_uid"));
            Map<String, Object> account = jdbc.queryForMap("SELECT a.handle,c.credential_version,c.credential_ciphertext FROM external_account a JOIN remote_user_credential c ON c.account_id=a.id WHERE a.id=? AND a.uid=? AND a.platform=? AND a.handle_key=? AND a.verified_identity=a.handle_key", task.get("account_id"), task.get("owner_uid"), platform, task.get("handle_key"));
            if (number(account.get("credential_version")) != number(task.get("credential_version"))) throw new RemoteSourceFailure(RemoteSourceFailure.Kind.AUTH_REQUIRED);
            RemoteSession session;
            try {
                session = RemoteSession.parse(platform, cipher.decryptSession(number(task.get("account_id")),
                        (String) task.get("owner_uid"), platform, (String) task.get("handle_key"),
                        (String) account.get("credential_ciphertext")));
            } catch (Exception e) {
                throw new RemoteSourceFailure(RemoteSourceFailure.Kind.AUTH_REQUIRED);
            }
            Runnable beforeRequest = () -> {
                rateGate.accept(platform);
                if (!store.authorize(id, token)) throw new PersonalRemoteTaskStore.Conflict("Remote session authorization changed");
            };
            try (PersonalRemoteTransport http = transports.open(platform, session, beforeRequest)) {
                AtomicReference<String> savedCipher = new AtomicReference<>((String) account.get("credential_ciphertext"));
                http.onSessionUpdate(replacement -> {
                    String encrypted;
                    try {
                        encrypted = cipher.encryptSession(number(task.get("account_id")), (String) task.get("owner_uid"),
                                platform, (String) task.get("handle_key"), replacement.cookieHeader(), false);
                    } catch (Exception e) { throw new RemoteSourceFailure(RemoteSourceFailure.Kind.AUTH_REQUIRED); }
                    if (!store.rotateSession(id, token, savedCipher.get(), encrypted)) throw new PersonalRemoteTaskStore.Conflict("Session changed during source rotation");
                    savedCipher.set(encrypted);
                });
                if("NOWCODER".equals(platform)){
                    runNowCoder(task,token,ref,(String)account.get("handle"),(String)judge.get("code"),http);return true;
                }
                PersonalRemoteSource source = new PersonalRemoteSource(ref, (String) account.get("handle"), http);
                String code = (String) judge.get("code"), language = (String) judge.get("language");
                boolean codeforces = "CODEFORCES".equals(platform);
                switch ((String) task.get("state")) {
                    case "PREPARING":
                        long codeforcesBaseline = codeforces ? source.baseline(source.recent()) : 0;
                        PersonalRemoteSource.Form form = source.form();
                        if (!Objects.equals(language, form.languages().get(task.get("language_id"))))
                            throw new RemoteSourceFailure(RemoteSourceFailure.Kind.LANGUAGE_CHANGED);
                        long baseline = codeforces ? codeforcesBaseline : source.baseline(source.recent());
                        PersonalRemoteTransport.Reply reply = source.post(form, (String) task.get("language_id"), code, () -> {
                            if (!store.beginPost(id, token, baseline)) throw new PersonalRemoteTaskStore.Conflict("Source POST authorization changed");
                        });
                        if (codeforces) {
                            PersonalRemoteTaskStore.Error reason = codeforcesPostRejection(reply);
                            LOG.info("Codeforces submission response: hojId={} httpStatus={} redirect={} challenge={} outcome={}",
                                    id, reply.status, reply.redirectTarget, reply.challenge, reason == null ? "UNCONFIRMED" : reason);
                            if (reason != null) {
                                store.review(id, token, reason);
                                break;
                            }
                            if ((reply.status == 302 || reply.status == 303)
                                    && reply.redirectTarget == PersonalRemoteTransport.RedirectTarget.HOME) {
                                inspectCodeforcesSubmissionHome(id, (String) account.get("handle"), http);
                            }
                        }
                        store.uncertain(id, token); // A response/redirect alone never proves acceptance.
                        break;
                    case "RECONCILING":
                        PersonalRemoteSource.Candidate found = source.reconcile(source.recent(), language, code,
                                number(task.get("baseline_id")), ((Timestamp) task.get("post_started_at")).getTime());
                        if (found == null) store.readFailed(id, token);
                        else store.accepted(id, token, found.id);
                        break;
                    case "POLLING":
                        PersonalRemoteSource.Candidate result = source.result(number(task.get("remote_submit_id")), language, code,
                                number(task.get("baseline_id")), ((Timestamp) task.get("post_started_at")).getTime());
                        if (result.verdict == null) store.waitingForResult(id, token);
                        else store.completed(id, token, () -> results.apply(id, result, 10));
                        break;
                    default:
                        throw new PersonalRemoteTaskStore.Conflict("Unsupported remote worker phase");
                }
            }
        } catch (PersonalRemoteTaskStore.Conflict ignored) {
            // Another owner/worker may have fenced us. Never mutate or retry using this stale lease.
        } catch (Exception failure) {
            failedStep(id, token, failure);
        }
        return true;
    }

    static PersonalRemoteTaskStore.Error codeforcesPostRejection(PersonalRemoteTransport.Reply reply) {
        if (reply.challenge || reply.status == 403) return PersonalRemoteTaskStore.Error.SOURCE_BLOCKED;
        if (reply.status == 401 || reply.redirectTarget == PersonalRemoteTransport.RedirectTarget.SIGN_IN)
            return PersonalRemoteTaskStore.Error.AUTH_REQUIRED;
        if (reply.status == 400 || reply.status == 415 || reply.status == 429) return PersonalRemoteTaskStore.Error.SOURCE_REJECTED;
        if (reply.status != 200) return null;
        Document page = Jsoup.parse(reply.body());
        if (page.selectFirst("form#enterForm, form[action=/enter]") != null) return PersonalRemoteTaskStore.Error.AUTH_REQUIRED;
        for (Element error : page.select("form.submit-form .error[class*=for__]")) {
            if (!error.hasText()) continue;
            if (error.text().startsWith("Please complete the anti-bot verification"))
                return PersonalRemoteTaskStore.Error.BROWSER_VERIFICATION_REQUIRED;
            if (error.hasClass("for__sourceCodeConfirmed")) return PersonalRemoteTaskStore.Error.SOURCE_CONFIRMATION_REQUIRED;
            if (error.hasClass("for__source") && error.text().equalsIgnoreCase("You have submitted exactly the same code before"))
                return PersonalRemoteTaskStore.Error.SOURCE_DUPLICATE;
            return PersonalRemoteTaskStore.Error.SOURCE_REJECTED;
        }
        return null;
    }

    private void inspectCodeforcesSubmissionHome(long id, String handle, PersonalRemoteTransport http) {
        PersonalRemoteTransport.Reply home;
        try {
            home = http.codeforcesSubmissionHome();
        } catch (RemoteSourceFailure failure) {
            LOG.info("Codeforces submission landing unavailable: hojId={} reason={}", id, failure.kind);
            return;
        }
        String identity = "UNKNOWN", notice = "UNREADABLE";
        if (home.status == 200 && !home.challenge) {
            Document page = Jsoup.parse(home.body());
            RemoteSessionIdentity.CodeforcesNavigation nav = RemoteSessionIdentity.codeforcesNavigation(page);
            if (nav.signedOut) identity = "SIGNED_OUT";
            else if (nav.owner != null) identity = nav.owner.equalsIgnoreCase(handle) ? "MATCHED" : "MISMATCH";
            notice = codeforcesHomeNotice(page);
        }
        LOG.info("Codeforces submission landing: hojId={} httpStatus={} challenge={} identity={} notice={}",
                id, home.status, home.challenge, identity, notice);
    }

    static String codeforcesHomeNotice(Document page) {
        // Codeforces writes its flash message next to reformatTimes in the page shell.
        for (Element script : page.select("script:not([src])")) {
            if (script.parents().stream().anyMatch(parent -> "pageContent".equals(parent.id()))) continue;
            Matcher flash = CODEFORCES_FLASH.matcher(script.data());
            if (!flash.find()) continue;
            String message = flash.group(1).trim().toLowerCase(Locale.ROOT);
            if (message.startsWith("please complete the anti-bot verification")) return "BROWSER_VERIFICATION_REQUIRED";
            if (message.equals("you should be logged in") || message.equals("you should be logged in.")) return "AUTH_REQUIRED";
            if (message.equals("invalid csrf token") || message.equals("invalid csrf token.")) return "CSRF_REJECTED";
            return "OTHER_NOTICE";
        }
        return "NONE";
    }

    private void runNowCoder(Map<String,Object> task,String token,RemoteProblemRef ref,String handle,String code,PersonalRemoteTransport http){
        long id=number(task.get("submit_id"));NowCoderTaskJournal journal=new NowCoderTaskJournal(jdbc,store.transactions(),store);NowCoderJudgeProtocol.Context context=journal.context(id);NowCoderJudgeProtocol protocol=new NowCoderJudgeProtocol(http);
        PersonalRemoteSource source=new PersonalRemoteSource(ref,handle,http);
        switch((String)task.get("state")){
            case "PREPARING":
                PersonalRemoteSource.Form form=source.form();Map<String,String> current=form.sourceContext();
                if(!context.questionId.equals(current.get("questionId")) || !context.problemId.equals(current.get("problemId")) || !context.contestId.equals(current.get("contestId")))throw new RemoteSourceFailure(RemoteSourceFailure.Kind.FORMAT_CHANGED);
                if(!context.languageName.equals(form.languages().get(context.languageId)))throw new RemoteSourceFailure(RemoteSourceFailure.Kind.LANGUAGE_CHANGED);
                long baseline=source.baseline(source.recent());
                NowCoderJudgeProtocol.Acknowledgement reply=protocol.submit(context,code,()->{if(!store.beginPost(id,token,baseline))throw new PersonalRemoteTaskStore.Conflict("Source POST authorization changed");});
                journal.acknowledged(id,token,reply);break;
            case "RECONCILING":case "POLLING":
                String job=journal.job(id);
                if(job==null){
                    source.reconcile(source.recent(),context.languageName,code,number(task.get("baseline_id")),((Timestamp)task.get("post_started_at")).getTime());
                    store.review(id,token,PersonalRemoteTaskStore.Error.POST_UNCERTAIN);
                }else{
                    NowCoderJudgeProtocol.Status status=protocol.status(context,job);
                    journal.result(id,token,status,()->results.apply(id,PersonalRemoteSource.nowcoderResult(context,status),10));
                }
                break;
            default:throw new PersonalRemoteTaskStore.Conflict("Unsupported source phase");
        }
    }

    private void failedStep(long id, String token, Exception failure) {
        try {
            Map<String, Object> current = jdbc.queryForMap("SELECT state,platform FROM personal_remote_task WHERE submit_id=? AND lease_token=?", id, token);
            if ("SUBMITTING".equals(current.get("state"))) {
                if ("CODEFORCES".equals(current.get("platform"))) {
                    Object cause = failure instanceof RemoteSourceFailure ? ((RemoteSourceFailure)failure).kind : failure.getClass().getSimpleName();
                    LOG.warn("Codeforces submission response unavailable: hojId={} reason={}", id, cause);
                }
                store.uncertain(id, token); // Includes errors and lost responses after the durable POST barrier.
            } else if (failure instanceof RemoteSourceFailure) {
                switch (((RemoteSourceFailure) failure).kind) {
                    case AUTH_REQUIRED: store.review(id, token, PersonalRemoteTaskStore.Error.AUTH_REQUIRED); break;
                    case SUBMIT_AUTH_REFUSED: store.review(id, token, PersonalRemoteTaskStore.Error.SUBMIT_AUTH_REFUSED); break;
                    case CHALLENGE: store.review(id, token, PersonalRemoteTaskStore.Error.SOURCE_BLOCKED); break;
                    case BROWSER_VERIFICATION_REQUIRED: store.review(id, token, PersonalRemoteTaskStore.Error.BROWSER_VERIFICATION_REQUIRED); break;
                    case LANGUAGE_CHANGED: store.review(id, token, PersonalRemoteTaskStore.Error.LANGUAGE_CHANGED); break;
                    case AMBIGUOUS_RESULT: store.review(id, token, PersonalRemoteTaskStore.Error.AMBIGUOUS_RESULT); break;
                    case FORMAT_CHANGED: store.review(id, token, PersonalRemoteTaskStore.Error.MANUAL_REVIEW); break;
                    default: store.readFailed(id, token);
                }
            } else {
                store.readFailed(id, token);
            }
        } catch (Exception ignored) {
            // A DB outage or expired lease leaves durable recovery to the next claimant, never a POST retry.
        }
    }

    public void finishStopped() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT t.submit_id,t.state FROM personal_remote_task t JOIN judge j ON j.submit_id=t.submit_id WHERE t.state IN ('FAILED','CANCELLED') AND (t.error_code IS NULL OR t.error_code<>'SOURCE_CHANGED') AND j.status IN (5,6,7,9,15) ORDER BY t.updated_at LIMIT 20");
        for (Map<String, Object> row : rows) {
            long id = number(row.get("submit_id"));
            int status = "CANCELLED".equals(row.get("state")) ? -4 : 10;
            store.finishStopped(id, () -> results.apply(id, null, status));
        }
    }

    private static long number(Object value) { return ((Number) value).longValue(); }
}
