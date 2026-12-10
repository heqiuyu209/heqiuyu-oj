package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SiteRatingCalculatorTest {
    @Test void equalOpponentsGainForWinningAndLoseForLosing() {
        Map<String, Integer> delta = SiteRatingCalculator.contest(Arrays.asList(player("a", 1400, 1), player("b", 1400, 2)));
        assertTrue(delta.get("a") > 0); assertTrue(delta.get("b") < 0);
        assertTrue(delta.get("a") + delta.get("b") <= 0);
    }
    @Test void tiesDoNotDependOnUserNameOrInputOrder() {
        List<SiteRatingCalculator.Player> players = Arrays.asList(player("a", 1400, 1.5), player("b", 1400, 1.5), player("c", 1400, 3));
        Map<String, Integer> first = SiteRatingCalculator.contest(players);
        assertEquals(first.get("a"), first.get("b"));
        List<SiteRatingCalculator.Player> reverse = new ArrayList<>(players); Collections.reverse(reverse);
        assertEquals(first, SiteRatingCalculator.contest(reverse));
    }
    @Test void beatingStrongerOpponentsProducesALargerChange() {
        int ordinary = SiteRatingCalculator.contest(Arrays.asList(player("a", 1400, 1), player("b", 1400, 2))).get("a");
        int upset = SiteRatingCalculator.contest(Arrays.asList(player("a", 1400, 1), player("b", 2000, 2))).get("a");
        assertTrue(upset > ordinary);
        assertTrue(SiteRatingCalculator.contest(Collections.singletonList(player("a", 1400, 1))).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> SiteRatingCalculator.contest(Arrays.asList(player("a", 1400, 1), player("a", 1400, 2))));
    }
    @Test void defaultsPreserveLegacyAndCalibratedNewcomersUpdateFaster() {
        List<SiteRatingCalculator.Player> players = Arrays.asList(player("a", 1400, 1), player("b", 1400, 2));
        Map<String, Integer> legacy = SiteRatingCalculator.contest(players);
        assertEquals(legacy, SiteRatingCalculator.contest(players, SiteRatingCalculator.DEFAULTS));
        SiteRatingCalculator.Parameters faster = new SiteRatingCalculator.Parameters(1400, 400, 0.5, 1.5, 5);
        assertTrue(SiteRatingCalculator.contest(players, faster).get("a") > legacy.get("a"));
        List<SiteRatingCalculator.Player> experienced = Arrays.asList(new SiteRatingCalculator.Player("a",1400,1,5),new SiteRatingCalculator.Player("b",1400,2,5));
        assertEquals(legacy, SiteRatingCalculator.contest(experienced, faster));
    }
    @Test void probabilityAndInvalidParametersAreChecked() {
        assertEquals(0.5, SiteRatingCalculator.winProbability(1400,1400,400));
        assertEquals(10.0/11, SiteRatingCalculator.winProbability(1800,1400,400), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> new SiteRatingCalculator.Parameters(1400,400,0.8,2,5));
        assertThrows(IllegalArgumentException.class, () -> new SiteRatingCalculator.Parameters(1400,Double.NaN,0.5,1,5));
        assertThrows(IllegalArgumentException.class, () -> SiteRatingCalculator.contest(Arrays.asList(player("a",1400,Double.NaN),player("b",1400,2))));
    }

    @Test void bucketedLookupMatchesBruteForceReferenceAcrossRandomContests() {
        Random random = new Random(20261210L);
        for (int round = 0; round < 30; round++) {
            int n = 2 + random.nextInt(45);
            double scale = 400 + random.nextInt(4) * 200;
            double lr = 0.5;
            double newcomerMult = random.nextBoolean() ? 1.5 : 1.0;
            SiteRatingCalculator.Parameters params = new SiteRatingCalculator.Parameters(1400, scale, lr, newcomerMult, 5);
            List<SiteRatingCalculator.Player> players = new ArrayList<>();
            int nextPlace = 1;
            for (int i = 0; i < n; ) {
                int tieSize = Math.min(n - i, 1 + random.nextInt(3));
                double place = (nextPlace + nextPlace + tieSize - 1) / 2.0;
                for (int t = 0; t < tieSize; t++) {
                    int r = 800 + random.nextInt(25) * 80;
                    int cnt = random.nextInt(8);
                    players.add(new SiteRatingCalculator.Player("u" + (i + t), r, place, cnt));
                }
                i += tieSize;
                nextPlace += tieSize;
            }
            assertEquals(bruteForce(players, params), SiteRatingCalculator.contest(players, params));
        }
    }

    private static Map<String, Integer> bruteForce(List<SiteRatingCalculator.Player> players, SiteRatingCalculator.Parameters params) {
        Map<String, Integer> delta = new LinkedHashMap<>();
        for (SiteRatingCalculator.Player player : players) {
            double target = Math.sqrt(player.place * bruteSeed(player.rating, player, players, params.scale));
            int low = 0, high = 8000;
            while (high - low > 1) {
                int mid = (low + high) / 2;
                if (bruteSeed(mid, player, players, params.scale) < target) high = mid; else low = mid;
            }
            double rate = params.learningRate * (player.ratedCount < params.newcomerContests ? params.newcomerMultiplier : 1);
            delta.put(player.uid, (int) ((low - player.rating) * rate));
        }
        int correction = -delta.values().stream().mapToInt(Integer::intValue).sum() / players.size() - 1;
        delta.replaceAll((uid, value) -> value + correction);
        List<SiteRatingCalculator.Player> strongest = new ArrayList<>(players);
        strongest.sort(Comparator.comparingInt((SiteRatingCalculator.Player p) -> p.rating).reversed().thenComparing(p -> p.uid));
        int count = Math.min(players.size(), (int) Math.round(4 * Math.sqrt(players.size())));
        int topSum = strongest.subList(0, count).stream().mapToInt(p -> delta.get(p.uid)).sum();
        int topCorrection = Math.min(0, Math.max(-10, -topSum / count));
        delta.replaceAll((uid, value) -> value + topCorrection);
        return delta;
    }

    private static double bruteSeed(int rating, SiteRatingCalculator.Player player, List<SiteRatingCalculator.Player> players, double scale) {
        double seed = 1;
        for (SiteRatingCalculator.Player other : players) {
            if (!other.uid.equals(player.uid)) seed += SiteRatingCalculator.winProbability(other.rating, rating, scale);
        }
        return seed;
    }

    private SiteRatingCalculator.Player player(String uid, int rating, double place) { return new SiteRatingCalculator.Player(uid, rating, place); }
}
