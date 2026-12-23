package com.blockandsole.shared.error;

import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.i18n.Lang;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.ProblemDetail;

/**
 * French for the error messages customers can see (D147). The code throws English; the French is looked up in
 * {@code i18n/errors.fr.txt} when the answer to a French page is written. Messages with a number or code in them are
 * matched by their pattern. A message that isn't listed (staff screens) stays English.
 */
public final class FrenchMessages {

    private static final Map<String, String> EXACT = new HashMap<>();
    private static final List<Template> TEMPLATES = new ArrayList<>();

    private record Template(Pattern english, String french) {
    }

    static {
        load();
    }

    private FrenchMessages() {
    }

    /** The message in the reader's language. */
    public static String in(Lang lang, String message) {
        return lang.fr() ? of(message) : message;
    }

    static String of(String message) {
        if (message == null) {
            return null;
        }
        String exact = EXACT.get(message);
        if (exact != null) {
            return exact;
        }
        for (Template t : TEMPLATES) {
            Matcher m = t.english().matcher(message);
            if (m.matches()) {
                String french = t.french();
                for (int i = 1; i <= m.groupCount(); i++) {
                    // Amounts use a decimal comma in French.
                    String value = m.group(i).replaceFirst("^(\\d+)\\.(\\d{2})$", "$1,$2");
                    int at = french.indexOf("{}");
                    french = french.substring(0, at) + value + french.substring(at + 2);
                }
                return french;
            }
        }
        return message;
    }

    /** Puts the detail and the field messages of an error answer in the reader's language. */
    public static ProblemDetail translate(ProblemDetail problem, Lang lang) {
        if (!lang.fr()) {
            return problem;
        }
        problem.setDetail(of(problem.getDetail()));
        if (problem.getProperties() != null && problem.getProperties().get("errors") instanceof List<?> errors) {
            problem.setProperty("errors", errors.stream()
                    .map(e -> e instanceof FieldErrorDto f ? new FieldErrorDto(f.field(), f.code(), of(f.message())) : e)
                    .toList());
        }
        return problem;
    }

    private static void load() {
        try (InputStream in = FrenchMessages.class.getResourceAsStream("/i18n/errors.fr.txt")) {
            List<String> lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
            for (int i = 0; i + 1 < lines.size(); i += 2) {
                String english = lines.get(i);
                if (!english.contains("{}")) {
                    EXACT.put(english, lines.get(i + 1));
                    continue;
                }
                List<String> parts = new ArrayList<>();
                for (String part : english.split("\\{}", -1)) {
                    parts.add(Pattern.quote(part));
                }
                TEMPLATES.add(new Template(Pattern.compile(String.join("(\\S+)", parts)), lines.get(i + 1)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
