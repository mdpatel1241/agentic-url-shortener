package orchestrator;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reliability numbers of one run. */
class Metrics {
    int retries;
    int reworks;
    int rollbacks;
    private int started;
    private int succeeded;
    private int mostAtOnce;
    private int recoveries;
    private long recoveryMillis;
    private final long startTime = System.currentTimeMillis();
    private final Map<String, Long> failedAt = new HashMap<>();

    void started(int runningNow) {
        started++;
        mostAtOnce = Math.max(mostAtOnce, runningNow);
    }

    void succeeded(String node) {
        succeeded++;
        Long failed = failedAt.remove(node);
        if (failed != null) {
            recoveries++;
            recoveryMillis += System.currentTimeMillis() - failed;
        }
    }

    void failed(String node) {
        failedAt.putIfAbsent(node, System.currentTimeMillis());
    }

    Map<String, Object> asMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("steps started", started);
        map.put("success rate", started == 0 ? "-" : succeeded * 100 / started + "%");
        map.put("most steps at once", mostAtOnce);
        map.put("retries", retries);
        map.put("sent back", reworks);
        map.put("rollbacks", rollbacks);
        map.put("mean time to recovery", recoveries == 0 ? "-" : recoveryMillis / recoveries + " ms");
        map.put("total time", System.currentTimeMillis() - startTime + " ms");
        return map;
    }
}
