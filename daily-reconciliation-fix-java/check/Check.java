import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.tools.ToolProvider;

/**
 * Run from the repository folder: java check/Check.java
 *
 * Part 1, the interview check: shows which of the 3 fixes work and whether today's report is what finance
 * expects. Each check is independent: one can pass while the others fail.
 *
 * Part 2, detailed tests:
 * BR-1 Ledger dollars and bank cents are compared in the same unit, to the cent.
 * BR-2 A payment with a RETURN line is reported as returned.
 * BR-3 The same trace_id is the same money and counts once; different trace_ids add up.
 * BR-4 A ledger payment with no CREDIT at the bank is missing_at_bank.
 * BR-5 A payment the bank credited that is not in the ledger is not_in_ledger.
 * EC-n are edge cases; DATA runs against today's files in data/.
 *
 * Exits with 1 if any fix or test fails.
 */
public class Check {
    static Class<?> reconcileClass;
    static Method settledCents, reconcile;
    static int testsPassed = 0, testsFailed = 0;

    static final Map<String, String> EXPECTED_TODAY = Map.of("P-1001", "matched", "P-1002", "matched",
            "P-1003", "matched", "P-1004", "returned", "P-1005", "matched", "P-1006", "matched",
            "P-1007", "matched", "P-1008", "matched", "P-1009", "missing_at_bank", "P-1010", "not_in_ledger");

    static Map<String, String> L(String pid, String amount) {
        return new HashMap<>(Map.of("payment_id", pid, "amount", amount, "status", "sent"));
    }

    static Map<String, String> B(String trace, String pid, long cents, String type) {
        return new HashMap<>(Map.of("trace_id", trace, "payment_id", pid, "amount_cents", String.valueOf(cents), "type", type));
    }

    /** Calls Reconcile.reconcile. Keeps the order Reconcile returns, so the report order can be tested. */
    @SuppressWarnings("unchecked")
    static Map<String, String> reconcile(List<Map<String, String>> ledger, List<Map<String, String>> bank) throws Exception {
        Map<String, Object> raw = (Map<String, Object>) reconcile.invoke(null, ledger, bank);
        Map<String, String> out = new LinkedHashMap<>();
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

    /** Calls Reconcile.load, which reads a CSV from data/. */
    @SuppressWarnings("unchecked")
    static List<Map<String, String>> loadCsv(String name) throws Exception {
        Method load = reconcileClass.getDeclaredMethod("load", String.class);
        load.setAccessible(true);
        return (List<Map<String, String>>) load.invoke(null, name);
    }

    // ---- Part 1: the 3 fixes ----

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

    // ---- Part 2: detailed tests ----

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (ok) testsPassed++; else testsFailed++;
    }

    static void checkEquals(String name, Object expected, Object actual) {
        boolean ok = expected.equals(actual);
        check(name + (ok ? "" : " (expected " + expected + ", got " + actual + ")"), ok);
    }

    interface Action { void run() throws Exception; }

    static Throwable unwrap(Throwable t) {
        return t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;
    }

    static void checkThrows(String name, Class<? extends Throwable> expected, Action action) {
        try {
            action.run();
            check(name + " (nothing thrown)", false);
        } catch (Throwable t) {
            Throwable cause = unwrap(t);
            boolean ok = expected.isInstance(cause);
            check(name + (ok ? "" : " (got " + cause.getClass().getSimpleName() + ")"), ok);
        }
    }

    /** Runs a group of tests; an unexpected exception counts as one failure and stops only that group. */
    static void group(String name, Action tests) {
        try {
            tests.run();
        } catch (Exception e) {
            check(name + ": stopped by " + unwrap(e), false);
        }
    }

    static String resultFor(String amount, long cents) throws Exception {
        return reconcile(List.of(L("A", amount)), List.of(B("t1", "A", cents, "CREDIT"))).get("A");
    }

    static void amounts() throws Exception {
        checkEquals("BR-1: 125.50 dollars matches 12550 cents", "matched", resultFor("125.50", 12550));
        checkEquals("BR-1: 19.99 dollars matches 1999 cents (not exact as double)", "matched", resultFor("19.99", 1999));
        checkEquals("BR-1: 310.10 dollars matches 31010 cents (not exact as double)", "matched", resultFor("310.10", 31010));
        checkEquals("EC-1: 0.10 dollars matches 10 cents", "matched", resultFor("0.10", 10));
        checkEquals("EC-2: one decimal place, 125.5 matches 12550", "matched", resultFor("125.5", 12550));
        checkEquals("EC-3: no decimal places, 840 matches 84000", "matched", resultFor("840", 84000));
        checkEquals("EC-4: one cent short is a mismatch (10.00 vs 999)", "amount_mismatch", resultFor("10.00", 999));
        checkEquals("EC-4: one cent over is a mismatch (10.00 vs 1001)", "amount_mismatch", resultFor("10.00", 1001));
        checkEquals("EC-5: dollars are not compared as raw cents (125.50 vs 125)", "amount_mismatch", resultFor("125.50", 125));
        checkEquals("EC-6: large amount beyond int range, 50000000.00 matches 5000000000", "matched", resultFor("50000000.00", 5_000_000_000L));
        checkEquals("EC-7: value outside the Long cache, 2500.00 matches 250000", "matched", resultFor("2500.00", 250000));
        checkThrows("EC-8: a fraction of a cent (1.005) fails loudly instead of rounding", ArithmeticException.class,
                () -> resultFor("1.005", 100));
    }

    static void returns() throws Exception {
        Map<String, String> r = reconcile(
                List.of(L("R", "50.00"), L("S", "50.00")),
                List.of(B("t1", "R", 5000, "CREDIT"), B("t2", "R", 5000, "RETURN"), B("t3", "S", 5000, "CREDIT")));
        checkEquals("BR-2: payment with a RETURN line is returned", "returned", r.get("R"));
        checkEquals("BR-2: payment without a RETURN line is not returned", "matched", r.get("S"));

        Map<String, String> wrongAmount = reconcile(List.of(L("R", "50.00")),
                List.of(B("t1", "R", 4000, "CREDIT"), B("t2", "R", 4000, "RETURN")));
        checkEquals("EC-9: returned wins over amount_mismatch", "returned", wrongAmount.get("R"));

        Map<String, String> returnOnly = reconcile(List.of(L("R", "50.00")),
                List.of(B("t2", "R", 5000, "RETURN")));
        checkEquals("EC-10: RETURN with no CREDIT line is returned, not missing_at_bank", "returned", returnOnly.get("R"));

        Map<String, String> partialReturn = reconcile(List.of(L("R", "50.00")),
                List.of(B("t1", "R", 5000, "CREDIT"), B("t2", "R", 1000, "RETURN")));
        checkEquals("EC-11: a partial RETURN is still returned", "returned", partialReturn.get("R"));

        checkEquals("EC-12: settledCents ignores RETURN amounts", Map.of("R", 5000L),
                settled(List.of(B("t1", "R", 5000, "CREDIT"), B("t2", "R", 5000, "RETURN"))));
    }

    static void duplicates() throws Exception {
        checkEquals("BR-3: the same trace sent twice counts once",
                Map.of("D", 2000L),
                settled(List.of(B("t9", "D", 2000, "CREDIT"), B("t9", "D", 2000, "CREDIT"))));
        checkEquals("BR-3: two different traces for one payment both count",
                Map.of("E", 3000L),
                settled(List.of(B("t10", "E", 1000, "CREDIT"), B("t11", "E", 2000, "CREDIT"))));
        checkEquals("EC-13: duplicate mixed with a split (t1, t1, t2) counts t1 once plus t2",
                Map.of("F", 3000L),
                settled(List.of(B("t1", "F", 1000, "CREDIT"), B("t1", "F", 1000, "CREDIT"),
                        B("t2", "F", 2000, "CREDIT"))));
        checkEquals("EC-14: the same trace sent three times counts once",
                Map.of("G", 700L),
                settled(List.of(B("t5", "G", 700, "CREDIT"), B("t5", "G", 700, "CREDIT"),
                        B("t5", "G", 700, "CREDIT"))));
        checkEquals("EC-15: a RETURN sharing a credit's trace_id does not block that credit",
                Map.of("H", 900L),
                settled(List.of(B("t7", "H", 900, "RETURN"), B("t7", "H", 900, "CREDIT"))));

        Map<String, String> r = reconcile(List.of(L("D", "20.00")),
                List.of(B("t9", "D", 2000, "CREDIT"), B("t9", "D", 2000, "CREDIT")));
        checkEquals("EC-16: a duplicated line no longer causes amount_mismatch", "matched", r.get("D"));

        Map<String, String> split = reconcile(List.of(L("E", "30.00")),
                List.of(B("t10", "E", 1000, "CREDIT"), B("t11", "E", 2000, "CREDIT")));
        checkEquals("EC-17: a payment settled in two parts matches the ledger total", "matched", split.get("E"));
    }

    static void missingAndUnknown() throws Exception {
        Map<String, String> r = reconcile(List.of(L("M", "10.00")), List.of(B("t1", "N", 1000, "CREDIT")));
        checkEquals("BR-4: ledger payment with no bank line is missing_at_bank", "missing_at_bank", r.get("M"));
        checkEquals("BR-5: bank credit not in the ledger is not_in_ledger", "not_in_ledger", r.get("N"));
        checkEquals("EC-18: empty bank file makes every payment missing_at_bank",
                Map.of("M", "missing_at_bank"), reconcile(List.of(L("M", "10.00")), List.of()));
        checkEquals("EC-19: empty files give an empty report", Map.of(), reconcile(List.of(), List.of()));
    }

    static void realData() throws Exception {
        List<Map<String, String>> ledger = loadCsv("ledger.csv");
        List<Map<String, String>> bank = loadCsv("bank_settlement.csv");
        checkEquals("DATA: data/ledger.csv has 9 payments", 9, ledger.size());
        checkEquals("DATA: data/bank_settlement.csv has 11 lines", 11, bank.size());

        Map<String, Long> settledToday = settled(bank);
        checkEquals("DATA: P-1007, sent twice as T-5007, settles 250000 cents once", 250000L, settledToday.get("P-1007"));
        checkEquals("DATA: P-1004 settles its CREDIT only (120000), not the RETURN", 120000L, settledToday.get("P-1004"));

        Map<String, String> report = reconcile(ledger, bank);
        checkEquals("DATA: today's report is what finance expects", EXPECTED_TODAY, report);
        checkEquals("DATA: report is sorted by payment_id",
                List.of("P-1001", "P-1002", "P-1003", "P-1004", "P-1005", "P-1006", "P-1007", "P-1008", "P-1009", "P-1010"),
                new ArrayList<>(report.keySet()));
    }

    // ---- Runner ----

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
            reconcileClass = new URLClassLoader(new URL[]{out.toUri().toURL()}).loadClass("Reconcile");
            settledCents = reconcileClass.getDeclaredMethod("settledCents", List.class);
            reconcile = reconcileClass.getDeclaredMethod("reconcile", List.class, List.class);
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

        String today;
        try {
            today = loaded && reconcile(rows("ledger.csv"), rows("bank_settlement.csv")).equals(EXPECTED_TODAY) ? "yes" : "no";
        } catch (Exception e) {
            today = "error";
        }
        System.out.println("Today's report as finance expects it: " + today);
        System.out.println("Data and check files " + digest("check/Check.java", "data/ledger.csv", "data/bank_settlement.csv"));

        System.out.println();
        System.out.println("Detailed tests");
        if (!loaded) {
            System.out.println("skipped: Reconcile.java did not load");
            System.exit(1);
        }
        group("amounts", Check::amounts);
        group("returns", Check::returns);
        group("duplicates", Check::duplicates);
        group("missing and unknown", Check::missingAndUnknown);
        group("today's data", Check::realData);
        System.out.println();
        System.out.println("passed: " + testsPassed + " / failed: " + testsFailed);

        System.exit(passed == fixes.length && "yes".equals(today) && testsFailed == 0 ? 0 : 1);
    }
}
