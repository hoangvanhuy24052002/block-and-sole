package com.blockandsole.shared.error;

import java.util.regex.Pattern;

/**
 * Makes third-party error text safe to log (spec section 20: no personal data in logs). Mail servers and the
 * database quote addresses and values in their messages; those parts are masked before anything is written.
 */
public final class LogSafe {

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    /** PostgreSQL's "Key (email)=(value) already exists": keep the column, drop the value. */
    private static final Pattern KEY_VALUE = Pattern.compile("(Key \\([^)]*\\))=\\((.*?)\\)( already exists| is not present)");
    /** PostgreSQL's "Failing row contains (every, value, of, the, row)." */
    private static final Pattern ROW = Pattern.compile("(Failing row contains) \\(.*\\)");
    private static final int MAX = 300;

    private LogSafe() {
    }

    public static String text(String message) {
        if (message == null) {
            return "";
        }
        String safe = mask(message);
        return safe.length() > MAX ? safe.substring(0, MAX) + "…" : safe;
    }

    private static String mask(String text) {
        String safe = KEY_VALUE.matcher(text).replaceAll("$1=(…)$3");
        safe = ROW.matcher(safe).replaceAll("$1 (…)");
        return EMAIL.matcher(safe).replaceAll("<email>");
    }

    /** The whole stack trace, with the messages masked. */
    public static String trace(Throwable error) {
        java.io.StringWriter out = new java.io.StringWriter();
        error.printStackTrace(new java.io.PrintWriter(out, true));
        return mask(out.toString());
    }

    /** The exception's type and its masked message. */
    public static String of(Throwable error) {
        return error.getClass().getSimpleName() + ": " + text(error.getMessage());
    }
}
