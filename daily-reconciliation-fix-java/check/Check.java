import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import javax.tools.ToolProvider;

/**
 * Run from the repository folder: java check/Check.java
 * Shows which of the 3 fixes work, for the interviewer. Do not edit anything in check/ or data/.
 * Each check is independent: one can pass while the others fail.
 */
public class Check {
    static Method settledCents, reconcile;

    static Map<String, String> L(String pid, String amount) {
        return new HashMap<>(Map.of("payment_id", pid, "amount", amount, "status", "sent"));
    }

    static Map<String, String> B(String trace, String pid, long cents, String type) {
        return new HashMap<>(Map.of("trace_id", trace, "payment_id", pid, "amount_cents", String.valueOf(cents), "type", type));
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> reconcile(List<Map<String, String>> ledger, List<Map<String, String>> bank) throws Exception {
        Map<String, Object> raw = (Map<String, Object>) reconcile.invoke(null, ledger, bank);
        Map<String, String> out = new HashMap<>();
        raw.forEach((k, v) -> out.put(k, String.valueOf(v)));
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Long> settled(List<Map<String, String>> bank) throws Exception {
        Map<String, Object> raw = (Map<String, Object>) settledCents.invoke(null, bank);
        Map<String, Long> out = new HashMap<>();
        raw.forEach((k, v) -> out.put(k, ((Number) v).longValue()));
        return out;
    }

    static boolean checkAmounts() throws Exception {
        Map<String, String> r = reconcile(List.of(L("A", "19.99"), L("B", "310.10"), L("C", "10.00")),
                List.of(B("t1", "A", 1999, "CREDIT"), B("t2", "B", 31010, "CREDIT"), B("t3", "C", 999, "CREDIT")));
        return "matched".equals(r.get("A")) && "matched".equals(r.get("B")) && "amount_mismatch".equals(r.get("C"));
    }

    static boolean checkReturns() throws Exception {
        Map<String, String> r = reconcile(List.of(L("R", "50.00"), L("S", "50.00")),
                List.of(B("t1", "R", 5000, "CREDIT"), B("t2", "R", 5000, "RETURN"), B("t3", "S", 5000, "CREDIT")));
        return "returned".equals(r.get("R")) && !"returned".equals(r.get("S"));
    }

    static boolean checkDuplicates() throws Exception {
        Map<String, Long> twice = settled(List.of(B("t9", "D", 2000, "CREDIT"), B("t9", "D", 2000, "CREDIT")));
        Map<String, Long> split = settled(List.of(B("t10", "E", 1000, "CREDIT"), B("t11", "E", 2000, "CREDIT")));
        return twice.equals(Map.of("D", 2000L)) && split.equals(Map.of("E", 3000L));
    }

    static List<Map<String, String>> rows(String name) throws Exception {
        List<String> lines = Files.readAllLines(Path.of("data", name));
        String[] header = lines.get(0).split(",");
        List<Map<String, String>> out = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) continue;
            String[] cells = line.split(",");
            Map<String, String> row = new HashMap<>();
            for (int i = 0; i < header.length; i++) row.put(header[i], cells[i]);
            out.add(row);
        }
        return out;
    }

    static String digest(String... paths) throws Exception {
        MessageDigest h = MessageDigest.getInstance("SHA-256");
        for (String p : paths) {
            h.update((p + "\0").getBytes("UTF-8"));
            h.update(Files.readAllBytes(Path.of(p)));
        }
        StringBuilder s = new StringBuilder();
        for (byte b : h.digest()) s.append(String.format("%02x", b));
        return s.substring(0, 8);
    }

    static boolean load() {
        try {
            Path out = Files.createTempDirectory("reconcile-check");
            int rc = ToolProvider.getSystemJavaCompiler().run(null, null, System.err, "-d", out.toString(), "Reconcile.java");
            if (rc != 0) {
                System.out.println("Reconcile.java does not compile (errors above)");
                return false;
            }
            Class<?> c = new URLClassLoader(new URL[]{out.toUri().toURL()}).loadClass("Reconcile");
            settledCents = c.getDeclaredMethod("settledCents", List.class);
            reconcile = c.getDeclaredMethod("reconcile", List.class, List.class);
            settledCents.setAccessible(true);
            reconcile.setAccessible(true);
            return true;
        } catch (Exception e) {
            System.out.println("Reconcile.java does not load: " + e);
            return false;
        }
    }

    interface Fix { boolean run() throws Exception; }

    public static void main(String[] args) throws Exception {
        if (!Files.exists(Path.of("Reconcile.java"))) {
            System.out.println("Run it from the repository folder: java check/Check.java");
            return;
        }
        boolean loaded = load();
        String[] labels = {"Fix 1 Amounts compared in the same unit, to the cent",
                "Fix 2 ACH returns reported as returned", "Fix 3 A line the bank sent twice counted once"};
        Fix[] fixes = {Check::checkAmounts, Check::checkReturns, Check::checkDuplicates};
        int passed = 0;
        for (int i = 0; i < fixes.length; i++) {
            String mark;
            try {
                boolean ok = loaded && fixes[i].run();
                mark = ok ? "pass" : "-";
                if (ok) passed++;
            } catch (Exception e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                mark = "error (" + t.getClass().getSimpleName() + ")";
            }
            System.out.println(labels[i] + ": " + mark);
        }
        System.out.println("Fixes working: " + passed + "/3");

        Map<String, String> expected = Map.of("P-1001", "matched", "P-1002", "matched", "P-1003", "matched",
                "P-1004", "returned", "P-1005", "matched", "P-1006", "matched", "P-1007", "matched",
                "P-1008", "matched", "P-1009", "missing_at_bank", "P-1010", "not_in_ledger");
        String today;
        try {
            today = loaded && reconcile(rows("ledger.csv"), rows("bank_settlement.csv")).equals(expected) ? "yes" : "no";
        } catch (Exception e) {
            today = "error";
        }
        System.out.println("Today's report as finance expects it: " + today);
        System.out.println("Data and check files " + digest("check/Check.java", "data/ledger.csv", "data/bank_settlement.csv"));
    }
}
