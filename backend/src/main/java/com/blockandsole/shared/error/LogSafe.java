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
    private static final int MAX = 300;

    private LogSafe() {
    }

    public static String text(String message) {
        if (message == null) {
            return "";
        }
        String safe = KEY_VALUE.matcher(message).replaceAll("$1=(…)$3");
        safe = EMAIL.matcher(safe).replaceAll("<email>");
        return safe.length() > MAX ? safe.substring(0, MAX) + "…" : safe;
    }

    /** The exception's type and its masked message. */
    public static String of(Throwable error) {
        return error.getClass().getSimpleName() + ": " + text(error.getMessage());
    }
}
