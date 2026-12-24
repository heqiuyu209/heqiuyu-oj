package top.hcode.hoj.manager.oj.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
public class AiCbmPolicyService {
    private static final Logger LOG = LoggerFactory.getLogger(AiCbmPolicyService.class);
    public static final int DEFAULT_MIN_FAIL_STREAK = 3;
    public static final long DEFAULT_COOLDOWN_SECONDS = 900L;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Autowired private JdbcTemplate jdbc;
    @Autowired(required = false) private StringRedisTemplate redis;
    @Autowired(required = false) private AiPolicyRegistry policyRegistry;

    public static final class Policy {
        public final int minFailStreak;
        public final long cooldownSeconds;
        public final boolean mutedToday;
        public final int shown14d;
        public final int clicked14d;
        public final int dismissed14d;

        public Policy(int minFailStreak, long cooldownSeconds, boolean mutedToday,
                      int shown14d, int clicked14d, int dismissed14d) {
            this.minFailStreak = minFailStreak;
            this.cooldownSeconds = cooldownSeconds;
            this.mutedToday = mutedToday;
            this.shown14d = shown14d;
            this.clicked14d = clicked14d;
            this.dismissed14d = dismissed14d;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("minFailStreak", minFailStreak);
            map.put("cooldownSeconds", cooldownSeconds);
            map.put("mutedToday", mutedToday);
            map.put("shown14d", shown14d);
            map.put("clicked14d", clicked14d);
            map.put("dismissed14d", dismissed14d);
            return map;
        }
    }

    public static Policy defaultPolicy() {
        return new Policy(DEFAULT_MIN_FAIL_STREAK, DEFAULT_COOLDOWN_SECONDS, false, 0, 0, 0);
    }

    public Policy resolve(String uid) {
        if (uid == null || uid.trim().isEmpty()) {
            return defaultPolicy();
        }
        int shown = 0;
        int clicked = 0;
        int dismissed = 0;
        int muteEvents = 0;
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT event_type, COUNT(*) AS cnt FROM ai_proactive_hint_event "
                            + "WHERE uid=? AND gmt_create >= NOW() - INTERVAL 14 DAY GROUP BY event_type",
                    uid
            );
            for (Map<String, Object> row : rows) {
                Object typeObj = row.get("event_type");
                Object cntObj = row.get("cnt");
                int cnt = cntObj instanceof Number ? ((Number) cntObj).intValue() : 0;
                String type = typeObj == null ? "" : String.valueOf(typeObj);
                if ("SHOWN".equals(type)) shown += cnt;
                else if ("CLICKED".equals(type)) clicked += cnt;
                else if ("DISMISSED".equals(type)) dismissed += cnt;
                else if ("MUTE_TODAY".equals(type)) muteEvents += cnt;
            }
        } catch (Exception e) {
            LOG.debug("Falling back to default CBM policy for {}: {}", uid, e.getMessage());
        }

        AiPolicyRegistry.IntBounds streakBounds = policyRegistry != null
                ? policyRegistry.cbmMinFailStreakBounds()
                : new AiPolicyRegistry.IntBounds(2, 5, DEFAULT_MIN_FAIL_STREAK);
        AiPolicyRegistry.LongBounds cooldownBounds = policyRegistry != null
                ? policyRegistry.cbmCooldownSecondsBounds()
                : new AiPolicyRegistry.LongBounds(600L, 1800L, DEFAULT_COOLDOWN_SECONDS);

        boolean mutedToday = isMutedToday(uid);
        int streak = streakBounds.defaultValue;
        long cooldown = cooldownBounds.defaultValue;
        int interactions = clicked + dismissed;

        if ((dismissed >= 4 && clicked == 0) || (interactions >= 5 && dismissed * 100 / interactions >= 80)) {
            streak = streakBounds.max;
            cooldown = cooldownBounds.max;
        } else if (dismissed >= 3 && dismissed > clicked * 2) {
            streak = Math.max(streakBounds.min, Math.min(streakBounds.max, 4));
            cooldown = Math.max(cooldownBounds.min, Math.min(cooldownBounds.max, 1200L));
        } else if (clicked >= 3 && clicked >= dismissed * 2) {
            streak = streakBounds.min;
            cooldown = cooldownBounds.min;
        }

        if (muteEvents >= 2) {
            streak = Math.min(streakBounds.max, Math.max(streak, 4));
            cooldown = Math.min(cooldownBounds.max, Math.max(cooldown, 1500L));
        }

        streak = Math.max(streakBounds.min, Math.min(streakBounds.max, streak));
        cooldown = Math.max(cooldownBounds.min, Math.min(cooldownBounds.max, cooldown));

        return new Policy(streak, cooldown, mutedToday, shown, clicked, dismissed);
    }

    public void muteToday(String uid) {
        if (uid == null || uid.trim().isEmpty() || redis == null) {
            return;
        }
        try {
            long ttl = secondsUntilShanghaiMidnight();
            redis.opsForValue().set(muteKey(uid), "1", ttl, TimeUnit.SECONDS);
        } catch (Exception e) {
            LOG.debug("Failed to persist CBM muteToday flag for {}: {}", uid, e.getMessage());
        }
    }

    private boolean isMutedToday(String uid) {
        if (redis == null) {
            return false;
        }
        try {
            return "1".equals(redis.opsForValue().get(muteKey(uid)));
        } catch (Exception e) {
            LOG.debug("Failed to read CBM muteToday flag for {}: {}", uid, e.getMessage());
            return false;
        }
    }

    private long secondsUntilShanghaiMidnight() {
        ZonedDateTime now = ZonedDateTime.now(SHANGHAI);
        ZonedDateTime nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(SHANGHAI);
        long seconds = Duration.between(now, nextMidnight).getSeconds();
        return Math.max(60L, Math.min(86400L, seconds));
    }

    private String muteKey(String uid) {
        String day = LocalDate.now(SHANGHAI).format(DateTimeFormatter.BASIC_ISO_DATE);
        return "ai:cbm:mute:" + uid + ":" + day;
    }
}
