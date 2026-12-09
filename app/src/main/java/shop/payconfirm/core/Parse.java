package shop.payconfirm.core;

import java.util.regex.*;

/** Turns a UPI-app notification (or bank SMS) into an amount and optional UTR if it is an incoming credit. */
public final class Parse {
    public static final class Credit {
        public final long amountPaise;
        public final String utr;
        Credit(long a, String u) { amountPaise = a; utr = u; }
    }

    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern CREDIT1 = Pattern.compile("\\b(credited|received|deposited|paid you|sent you|has sent)\\b", F);
    private static final Pattern CREDIT2 = Pattern.compile("\\bsent\\s+(?:Rs\\.?|INR|₹)\\s*[\\d,]+(?:\\.\\d{1,2})?\\s+to\\s+you(?:r)?\\b", F);
    private static final Pattern NEG = Pattern.compile(
        "\\b(debited|withdrawn|spent|requested|request(?:s|ed)? money)\\b|\\b(?:you|u) (?:paid|sent)\\b|\\bpaid to (?!you\\b|your\\b)|\\bsent to (?!you\\b|your\\b)", F);
    private static final String MONEY = "(?:Rs\\.?|INR|₹)\\s*([\\d,]+(?:\\.\\d{1,2})?)";
    private static final Pattern M1 = Pattern.compile("(?:credited|received|deposited|paid you)\\D{0,25}?" + MONEY, F);
    private static final Pattern M2 = Pattern.compile(MONEY, F);
    private static final Pattern U1 = Pattern.compile("(?:Ref(?:erence)?\\.?\\s*(?:No\\.?|Number)?|UTR|RRN)\\s*[:\\-]?\\s*(\\d{12})", F);
    private static final Pattern U2 = Pattern.compile("\\b(\\d{12})\\b");

    private Parse() {}

    public static Credit parseCredit(String text, String accountLast4) {
        String t = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return null;
        if (!(CREDIT1.matcher(t).find() || CREDIT2.matcher(t).find())) return null;
        if (NEG.matcher(t).find()) return null;
        if (accountLast4 != null && !accountLast4.isEmpty() && !t.contains(accountLast4)) return null;
        Matcher m = M1.matcher(t);
        if (!m.find()) { m = M2.matcher(t); if (!m.find()) return null; }
        long paise;
        try { paise = Math.round(Double.parseDouble(m.group(1).replace(",", "")) * 100); }
        catch (NumberFormatException e) { return null; }
        if (paise <= 0) return null;
        Matcher u = U1.matcher(t);
        String utr = null;
        if (u.find()) utr = u.group(1);
        else { u = U2.matcher(t); if (u.find()) utr = u.group(1); }
        return new Credit(paise, utr);
    }
}
