package top.hcode.hoj.judge.remote;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import top.hcode.hoj.config.SwitchConfig;
import top.hcode.hoj.dao.judge.RemoteJudgeAccountEntityService;
import top.hcode.hoj.pojo.entity.judge.RemoteJudgeAccount;
import top.hcode.hoj.utils.Constants;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Component
@Slf4j(topic = "hoj")
public class RemoteJudgeAccountPool {
    private final RemoteJudgeAccountEntityService accounts;

    public RemoteJudgeAccountPool(RemoteJudgeAccountEntityService accounts) {
        this.accounts = accounts;
    }

    public void validate(SwitchConfig config) {
        desiredAccounts(config);
    }

    public boolean sameAccounts(SwitchConfig first, SwitchConfig second) {
        return desiredAccounts(first).equals(desiredAccounts(second));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void reconcile(SwitchConfig config) {
        Map<String, Map<String, String>> missing = desiredAccounts(config);
        List<RemoteJudgeAccount> existing = accounts.list(new QueryWrapper<RemoteJudgeAccount>()
                .in("oj", missing.keySet()).orderByAsc("status", "id").last("FOR UPDATE"));
        for (RemoteJudgeAccount account : existing) {
            Map<String, String> platform = missing.get(account.getOj().trim().toUpperCase(Locale.ROOT));
            if (platform == null) {
                continue;
            }
            String password = platform.remove(account.getUsername());
            if (password == null) {
                if (!accounts.removeById(account.getId())) {
                    throw new IllegalStateException("Could not remove the retired remote judge account");
                }
            } else if (!Objects.equals(account.getPassword(), password)) {
                if (!accounts.update(new UpdateWrapper<RemoteJudgeAccount>()
                        .eq("id", account.getId()).set("password", password))) {
                    throw new IllegalStateException("Could not update the remote judge account");
                }
            }
        }

        List<RemoteJudgeAccount> added = new ArrayList<>();
        missing.forEach((oj, entries) -> entries.forEach((name, password) ->
                added.add(new RemoteJudgeAccount().setOj(oj).setUsername(name)
                        .setPassword(password).setStatus(true).setVersion(0L))));
        if (!added.isEmpty() && !accounts.saveBatch(added)) {
            throw new IllegalStateException("Could not add the new remote judge accounts");
        }
    }

    private Map<String, Map<String, String>> desiredAccounts(SwitchConfig config) {
        Map<String, Map<String, String>> platforms = new LinkedHashMap<>();
        platforms.put(Constants.RemoteOJ.CODEFORCES.getName(),
                accountPairs(Constants.RemoteOJ.CODEFORCES, config.getCfUsernameList(), config.getCfPasswordList()));
        platforms.put(Constants.RemoteOJ.HDU.getName(),
                accountPairs(Constants.RemoteOJ.HDU, config.getHduUsernameList(), config.getHduPasswordList()));
        platforms.put(Constants.RemoteOJ.POJ.getName(),
                accountPairs(Constants.RemoteOJ.POJ, config.getPojUsernameList(), config.getPojPasswordList()));
        platforms.put(Constants.RemoteOJ.SPOJ.getName(),
                accountPairs(Constants.RemoteOJ.SPOJ, config.getSpojUsernameList(), config.getSpojPasswordList()));
        platforms.put(Constants.RemoteOJ.ATCODER.getName(),
                accountPairs(Constants.RemoteOJ.ATCODER, config.getAtcoderUsernameList(), config.getAtcoderPasswordList()));
        platforms.put(Constants.RemoteOJ.LIBRE.getName(),
                accountPairs(Constants.RemoteOJ.LIBRE, config.getLibreojUsernameList(), config.getLibreojPasswordList()));
        return platforms;
    }

    private Map<String, String> accountPairs(Constants.RemoteOJ platform, List<String> usernames, List<String> passwords) {
        List<String> names = usernames == null ? Collections.emptyList() : usernames;
        List<String> secrets = passwords == null ? Collections.emptyList() : passwords;
        if (names.size() != secrets.size()) {
            log.warn("[Remote Judge Accounts] [{}]: Username entries: {}, password entries: {}",
                    platform.getName(), names.size(), secrets.size());
            throw new IllegalArgumentException(platform.getName() + " 的评测账号与密码数量不一致");
        }
        Map<String, String> pairs = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            String password = secrets.get(i);
            if (!StringUtils.hasText(name) && !StringUtils.hasText(password)) {
                continue;
            }
            if (!StringUtils.hasText(name) || !StringUtils.hasText(password) || name.length() > 255 || password.length() > 255) {
                throw new IllegalArgumentException(platform.getName() + " 的评测账号或密码为空或超过长度限制");
            }
            String previous = pairs.putIfAbsent(name, password);
            if (previous != null && !previous.equals(password)) {
                throw new IllegalArgumentException(platform.getName() + " 的同一评测账号配置了多个密码");
            }
        }
        return pairs;
    }
}
