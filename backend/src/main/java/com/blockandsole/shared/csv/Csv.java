package com.blockandsole.shared.csv;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A small RFC 4180 CSV reader and writer (no library, D46).
 * <ul>
 *   <li>Reading accepts commas, double-quoted fields with doubled quotes inside, CRLF or LF line ends, and a
 *       UTF-8 byte-order mark. Blank lines are skipped.</li>
 *   <li>Writing quotes a field only when needed and guards against spreadsheet formula injection: a text cell
 *       that starts with {@code = + - @}, a tab or a carriage return gets a leading apostrophe, so a spreadsheet
 *       shows it as text instead of running it. {@link #unguard} removes that apostrophe again on import.</li>
 * </ul>
 */
public final class Csv {

    private static final Set<Character> FORMULA_START = Set.of('=', '+', '-', '@', '\t', '\r');

    private Csv() {
    }

    /** A parsed row with its line number in the file (1 = header), for error messages. */
    public record Row(int line, List<String> cells) {
    }

    /** Thrown when the text is not valid CSV (an unclosed quote, for example). */
    public static class CsvFormatException extends RuntimeException {
        private final int line;

        public CsvFormatException(int line, String message) {
            super(message);
            this.line = line;
        }

        public int line() {
            return line;
        }
    }

    public static List<Row> parse(String text) {
        String s = text.startsWith("﻿") ? text.substring(1) : text;
        List<Row> rows = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        int line = 1;
        int rowStart = 1;
        boolean quoted = false;
        boolean wasQuoted = false;
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '"') {
                        cell.append('"');
                        i += 2;
                        continue;
                    }
                    quoted = false;
                    i++;
                    continue;
                }
                if (c == '\n') {
                    line++;
                }
                cell.append(c);
                i++;
                continue;
            }
            switch (c) {
                case '"' -> {
                    if (cell.length() > 0) {
                        throw new CsvFormatException(line, "A quote appears in the middle of a field on line " + line + ".");
                    }
                    quoted = true;
                    wasQuoted = true;
                    i++;
                }
                case ',' -> {
                    cells.add(cell.toString());
                    cell.setLength(0);
                    wasQuoted = false;
                    i++;
                }
                case '\r', '\n' -> {
                    cells.add(cell.toString());
                    cell.setLength(0);
                    if (!(cells.size() == 1 && cells.get(0).isEmpty() && !wasQuoted)) {
                        rows.add(new Row(rowStart, List.copyOf(cells)));
                    }
                    cells.clear();
                    wasQuoted = false;
                    i += (c == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') ? 2 : 1;
                    line++;
                    rowStart = line;
                }
                default -> {
                    if (wasQuoted) {
                        throw new CsvFormatException(line, "Unexpected text after a closing quote on line " + line + ".");
                    }
                    cell.append(c);
                    i++;
                }
            }
        }
        if (quoted) {
            throw new CsvFormatException(rowStart, "A quoted field starting on line " + rowStart + " is never closed.");
        }
        if (cell.length() > 0 || !cells.isEmpty() || wasQuoted) {
            cells.add(cell.toString());
            rows.add(new Row(rowStart, List.copyOf(cells)));
        }
        return rows;
    }

    /** Writes one CSV line (with CRLF) of text cells; nulls become empty cells. */
    public static void writeRow(StringBuilder out, List<?> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(escape(cells.get(i)));
        }
        out.append("\r\n");
    }

    static String escape(Object value) {
        if (value == null) {
            return "";
        }
        String s = value.toString();
        if (value instanceof CharSequence && !s.isEmpty() && FORMULA_START.contains(s.charAt(0))) {
            s = "'" + s;
        }
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }

    /** Reverses the formula guard added by {@link #writeRow}: {@code '=x} becomes {@code =x}. */
    public static String unguard(String cell) {
        if (cell.length() >= 2 && cell.charAt(0) == '\'' && FORMULA_START.contains(cell.charAt(1))) {
            return cell.substring(1);
        }
        return cell;
    }
}
