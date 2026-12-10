package top.hcode.hoj.manager.oj;

import java.util.*;

/** Station contest rating: CF-style multiplayer Elo. */
public final class SiteRatingCalculator {
    public static final int CONTEST_INITIAL = 1400;
    public static final Parameters DEFAULTS = new Parameters(CONTEST_INITIAL, 400, 0.5, 1, 5);
    private SiteRatingCalculator() {}

    /** Version these parameters with a chronological replay when recalibrating. */
    public static final class Parameters {
        public final int initialRating, newcomerContests;
        public final double scale, learningRate, newcomerMultiplier;
        public Parameters(int initialRating, double scale, double learningRate, double newcomerMultiplier, int newcomerContests) {
            if (initialRating < 0 || initialRating > 8000 || !Double.isFinite(scale) || scale < 100 || scale > 2000
                    || !Double.isFinite(learningRate) || learningRate <= 0 || learningRate > 1
                    || !Double.isFinite(newcomerMultiplier) || newcomerMultiplier < 1 || newcomerMultiplier > 3
                    || learningRate * newcomerMultiplier > 1 || newcomerContests < 0 || newcomerContests > 50)
                throw new IllegalArgumentException("Invalid contest rating parameters");
            this.initialRating = initialRating; this.scale = scale; this.learningRate = learningRate;
            this.newcomerMultiplier = newcomerMultiplier; this.newcomerContests = newcomerContests;
        }
    }

    public static final class Player {
        public final String uid;
        public final int rating;
        public final double place;
        public final int ratedCount;
        public Player(String uid, int rating, double place) { this(uid, rating, place, 0); }
        public Player(String uid, int rating, double place, int ratedCount) {
            this.uid = uid; this.rating = rating; this.place = place; this.ratedCount = ratedCount;
        }
    }

    public static double winProbability(int leftRating, int rightRating, double scale) {
        if (!Double.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Invalid probability scale");
        return 1.0 / (1 + Math.pow(10, ((double) rightRating - leftRating) / scale));
    }

    private static double seed(int rating, Player player, List<Player> players, double scale) {
        double seed = 1;
        for (Player other : players) if (!other.uid.equals(player.uid))
            seed += winProbability(other.rating, rating, scale);
        return seed;
    }

    public static Map<String, Integer> contest(List<Player> players) {
        return contest(players, DEFAULTS);
    }

    public static Map<String, Integer> contest(List<Player> players, Parameters parameters) {
        Objects.requireNonNull(parameters, "parameters");
        Map<String, Integer> delta = new LinkedHashMap<>();
        if (players.size() < 2) return delta;
        Set<String> ids = new HashSet<>();
        for (Player player : players) {
            if (player.uid == null || player.uid.isEmpty() || !ids.add(player.uid) || !Double.isFinite(player.place)
                    || player.place < 1 || player.place > players.size() || player.ratedCount < 0)
                throw new IllegalArgumentException("Invalid contest rating population");
            double target = Math.sqrt(player.place * seed(player.rating, player, players, parameters.scale));
            int low = 0, high = 8000;
            while (high - low > 1) {
                int mid = (low + high) / 2;
                if (seed(mid, player, players, parameters.scale) < target) high = mid; else low = mid;
            }
            double rate = parameters.learningRate * (player.ratedCount < parameters.newcomerContests ? parameters.newcomerMultiplier : 1);
            delta.put(player.uid, (int) ((low - player.rating) * rate));
        }
        int correction = -delta.values().stream().mapToInt(Integer::intValue).sum() / players.size() - 1;
        delta.replaceAll((uid, value) -> value + correction);
        List<Player> strongest = new ArrayList<>(players);
        strongest.sort(Comparator.comparingInt((Player p) -> p.rating).reversed().thenComparing(p -> p.uid));
        int count = Math.min(players.size(), (int) Math.round(4 * Math.sqrt(players.size())));
        int topSum = strongest.subList(0, count).stream().mapToInt(p -> delta.get(p.uid)).sum();
        int topCorrection = Math.min(0, Math.max(-10, -topSum / count));
        delta.replaceAll((uid, value) -> value + topCorrection);
        return delta;
    }
}
