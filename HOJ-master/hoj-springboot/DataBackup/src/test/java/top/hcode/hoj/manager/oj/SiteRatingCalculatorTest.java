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
    private SiteRatingCalculator.Player player(String uid, int rating, double place) { return new SiteRatingCalculator.Player(uid, rating, place); }
}
