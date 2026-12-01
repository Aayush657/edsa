package edsa.core;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * What a duty is worth on the workload credit ledger.
 *
 * <p>A regular assigned duty is worth nothing extra — it is the job. A duty taken over
 * voluntarily from a colleague earns {@code voluntaryDuty}; covering for a colleague on
 * confirmed leave earns {@code emergencyCover}; a duty missed through confirmed leave costs
 * {@code missedDuty} (zero switches that off). Every {@code perLeaveCredit} credits may be
 * redeemed for one leave credit, subject to an administrator's approval.
 */
public record CreditRules(BigDecimal voluntaryDuty, BigDecimal emergencyCover, BigDecimal missedDuty,
                          BigDecimal perLeaveCredit) {

    public CreditRules {
        if (perLeaveCredit == null || perLeaveCredit.signum() <= 0) {
            throw new IllegalArgumentException("Credits per leave credit must be greater than zero");
        }
    }

    public static CreditRules defaults() {
        return new CreditRules(BigDecimal.ONE, new BigDecimal("1.5"), new BigDecimal("-1"), new BigDecimal("5"));
    }

    /** Whole leave credits an available balance pays for; never negative. */
    public int leaveCreditsFor(BigDecimal available) {
        if (available == null || available.signum() <= 0) {
            return 0;
        }
        return available.divide(perLeaveCredit, 0, RoundingMode.FLOOR).intValue();
    }

    /** "+1.5", "−1" or "0": a credit amount as a page shows it, with a real minus sign. */
    public static String signed(BigDecimal amount) {
        if (amount == null || amount.signum() == 0) {
            return "0";
        }
        String plain = amount.abs().stripTrailingZeros().toPlainString();
        return (amount.signum() > 0 ? "+" : "−") + plain;
    }

    /** "1.5" or "5": a positive amount without a sign. */
    public static String plain(BigDecimal amount) {
        return amount == null ? "0" : amount.stripTrailingZeros().toPlainString();
    }
}
