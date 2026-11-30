package arondight.balance;

public final class LoomSite {

    public static final float NEAR_LY = 18f;

    public static final float WIDEN_BAND_LY = 6f;

    private LoomSite() {}

    public static int[] pool(boolean[] eligible, float[] distLY, boolean[] unexplored) {
        int n = eligible.length;
        float nearest = Float.MAX_VALUE;
        boolean any = false;
        for (int i = 0; i < n; i++) {
            if (!eligible[i]) {
                continue;
            }
            any = true;
            nearest = Math.min(nearest, dist(distLY, i));
        }
        if (!any) {
            return new int[0];
        }
        float reach = nearest <= NEAR_LY ? NEAR_LY : nearest + WIDEN_BAND_LY;

        int inReach = 0;
        int fresh = 0;
        for (int i = 0; i < n; i++) {
            if (!eligible[i] || dist(distLY, i) > reach) {
                continue;
            }
            inReach++;
            if (unexplored[i]) {
                fresh++;
            }
        }
        boolean freshOnly = fresh > 0;
        int[] pool = new int[freshOnly ? fresh : inReach];
        int at = 0;
        for (int i = 0; i < n; i++) {
            if (!eligible[i] || dist(distLY, i) > reach) {
                continue;
            }
            if (freshOnly && !unexplored[i]) {
                continue;
            }
            pool[at++] = i;
        }
        return pool;
    }

    private static float dist(float[] distLY, int i) {
        float d = distLY[i];
        return d >= 0f ? d : 0f;
    }
}
