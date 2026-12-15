import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests for Reconcile.java, no dependencies. Run from this folder:
 *
 *   javac -d out Reconcile.java Checks.java && java -cp out Checks
 *
 * BR-1 Ledger dollars and bank cents are compared in the same unit, to the cent.
 * BR-2 A payment with a RETURN line is reported as returned.
 * BR-3 The same trace_id is the same money and counts once; different trace_ids add up.
 * BR-4 A ledger payment with no CREDIT at the bank is missing_at_bank.
 * BR-5 A payment the bank credited that is not in the ledger is not_in_ledger.
 */
public class Checks {

    static int passed = 0, failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (ok) passed++; else failed++;
    }

    static void checkEquals(String name, Object expected, Object actual) {
        boolean ok = expected.equals(actual);
        check(name + (ok ? "" : " (expected " + expected + ", got " + actual + ")"), ok);
    }

    static void checkThrows(String name, Class<? extends Throwable> expected, Runnable action) {
        try {
            action.run();
            check(name + " (nothing thrown)", false);
        } catch (Throwable t) {
            check(name + (expected.isInstance(t) ? "" : " (got " + t.getClass().getSimpleName() + ")"), expected.isInstance(t));
        }
    }

    static Map<String, String> ledger(String pid, String amount) {
        return new HashMap<>(Map.of("payment_id", pid, "amount", amount, "status", "sent"));
    }

    static Map<String, String> bank(String trace, String pid, long cents, String type) {
        return new HashMap<>(Map.of("trace_id", trace, "payment_id", pid, "amount_cents", String.valueOf(cents), "type", type));
    }

    static String resultFor(String amount, long cents) {
        return Reconcile.reconcile(List.of(ledger("A", amount)), List.of(bank("t1", "A", cents, "CREDIT"))).get("A");
    }

    public static void main(String[] args) throws Exception {
        amounts();
        returns();
        duplicates();
        missingAndUnknown();
        realData();
        checkerScript();

        System.out.println();
        System.out.println("passed: " + passed + " / failed: " + failed);
        System.exit(failed == 0 ? 0 : 1);
    }

    static void amounts() {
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

    static void returns() {
        Map<String, String> r = Reconcile.reconcile(
                List.of(ledger("R", "50.00"), ledger("S", "50.00")),
                List.of(bank("t1", "R", 5000, "CREDIT"), bank("t2", "R", 5000, "RETURN"), bank("t3", "S", 5000, "CREDIT")));
        checkEquals("BR-2: payment with a RETURN line is returned", "returned", r.get("R"));
        checkEquals("BR-2: payment without a RETURN line is not returned", "matched", r.get("S"));

        Map<String, String> wrongAmount = Reconcile.reconcile(List.of(ledger("R", "50.00")),
                List.of(bank("t1", "R", 4000, "CREDIT"), bank("t2", "R", 4000, "RETURN")));
        checkEquals("EC-9: returned wins over amount_mismatch", "returned", wrongAmount.get("R"));

        Map<String, String> returnOnly = Reconcile.reconcile(List.of(ledger("R", "50.00")),
                List.of(bank("t2", "R", 5000, "RETURN")));
        checkEquals("EC-10: RETURN with no CREDIT line is returned, not missing_at_bank", "returned", returnOnly.get("R"));

        Map<String, String> partialReturn = Reconcile.reconcile(List.of(ledger("R", "50.00")),
                List.of(bank("t1", "R", 5000, "CREDIT"), bank("t2", "R", 1000, "RETURN")));
        checkEquals("EC-11: a partial RETURN is still returned", "returned", partialReturn.get("R"));

        Map<String, Long> settled = Reconcile.settledCents(
                List.of(bank("t1", "R", 5000, "CREDIT"), bank("t2", "R", 5000, "RETURN")));
        checkEquals("EC-12: settledCents ignores RETURN amounts", Map.of("R", 5000L), settled);
    }

    static void duplicates() {
        checkEquals("BR-3: the same trace sent twice counts once",
                Map.of("D", 2000L),
                Reconcile.settledCents(List.of(bank("t9", "D", 2000, "CREDIT"), bank("t9", "D", 2000, "CREDIT"))));
        checkEquals("BR-3: two different traces for one payment both count",
                Map.of("E", 3000L),
                Reconcile.settledCents(List.of(bank("t10", "E", 1000, "CREDIT"), bank("t11", "E", 2000, "CREDIT"))));
        checkEquals("EC-13: duplicate mixed with a split (t1, t1, t2) counts t1 once plus t2",
                Map.of("F", 3000L),
                Reconcile.settledCents(List.of(bank("t1", "F", 1000, "CREDIT"), bank("t1", "F", 1000, "CREDIT"),
                        bank("t2", "F", 2000, "CREDIT"))));
        checkEquals("EC-14: the same trace sent three times counts once",
                Map.of("G", 700L),
                Reconcile.settledCents(List.of(bank("t5", "G", 700, "CREDIT"), bank("t5", "G", 700, "CREDIT"),
                        bank("t5", "G", 700, "CREDIT"))));
        checkEquals("EC-15: a RETURN sharing a credit's trace_id does not block that credit",
                Map.of("H", 900L),
                Reconcile.settledCents(List.of(bank("t7", "H", 900, "RETURN"), bank("t7", "H", 900, "CREDIT"))));

        Map<String, String> r = Reconcile.reconcile(List.of(ledger("D", "20.00")),
                List.of(bank("t9", "D", 2000, "CREDIT"), bank("t9", "D", 2000, "CREDIT")));
        checkEquals("EC-16: a duplicated line no longer causes amount_mismatch", "matched", r.get("D"));

        Map<String, String> split = Reconcile.reconcile(List.of(ledger("E", "30.00")),
                List.of(bank("t10", "E", 1000, "CREDIT"), bank("t11", "E", 2000, "CREDIT")));
        checkEquals("EC-17: a payment settled in two parts matches the ledger total", "matched", split.get("E"));
    }

    static void missingAndUnknown() {
        Map<String, String> r = Reconcile.reconcile(List.of(ledger("M", "10.00")), List.of(bank("t1", "N", 1000, "CREDIT")));
        checkEquals("BR-4: ledger payment with no bank line is missing_at_bank", "missing_at_bank", r.get("M"));
        checkEquals("BR-5: bank credit not in the ledger is not_in_ledger", "not_in_ledger", r.get("N"));
        checkEquals("EC-18: empty bank file makes every payment missing_at_bank",
                Map.of("M", "missing_at_bank"), Reconcile.reconcile(List.of(ledger("M", "10.00")), List.of()));
        checkEquals("EC-19: empty files give an empty report", Map.of(), Reconcile.reconcile(List.of(), List.of()));
    }

    static void realData() throws IOException {
        List<Map<String, String>> ledger = Reconcile.load("ledger.csv");
        List<Map<String, String>> bank = Reconcile.load("bank_settlement.csv");
        checkEquals("DATA: data/ledger.csv has 9 payments", 9, ledger.size());
        checkEquals("DATA: data/bank_settlement.csv has 11 lines", 11, bank.size());

        Map<String, Long> settled = Reconcile.settledCents(bank);
        checkEquals("DATA: P-1007, sent twice as T-5007, settles 250000 cents once", 250000L, settled.get("P-1007"));
        checkEquals("DATA: P-1004 settles its CREDIT only (120000), not the RETURN", 120000L, settled.get("P-1004"));

        Map<String, String> expected = Map.of("P-1001", "matched", "P-1002", "matched", "P-1003", "matched",
                "P-1004", "returned", "P-1005", "matched", "P-1006", "matched", "P-1007", "matched",
                "P-1008", "matched", "P-1009", "missing_at_bank", "P-1010", "not_in_ledger");
        Map<String, String> report = Reconcile.reconcile(ledger, bank);
        checkEquals("DATA: today's report is what finance expects", expected, report);
        checkEquals("DATA: report is sorted by payment_id",
                List.of("P-1001", "P-1002", "P-1003", "P-1004", "P-1005", "P-1006", "P-1007", "P-1008", "P-1009", "P-1010"),
                new ArrayList<>(report.keySet()));
    }

    static void checkerScript() throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process p = new ProcessBuilder(java, "check/Check.java").redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = p.waitFor();
        checkEquals("CHECK: check/Check.java exits cleanly", 0, exit);
        check("CHECK: check/Check.java reports Fix 1 pass", out.contains("Fix 1 Amounts compared in the same unit, to the cent: pass"));
        check("CHECK: check/Check.java reports Fix 2 pass", out.contains("Fix 2 ACH returns reported as returned: pass"));
        check("CHECK: check/Check.java reports Fix 3 pass", out.contains("Fix 3 A line the bank sent twice counted once: pass"));
        check("CHECK: check/Check.java reports 3/3", out.contains("Fixes working: 3/3"));
        check("CHECK: check/Check.java confirms today's report", out.contains("Today's report as finance expects it: yes"));
        check("CHECK: data/ and check/ files are unmodified (digest 71ec9c91)", out.contains("Data and check files 71ec9c91"));
    }
}
