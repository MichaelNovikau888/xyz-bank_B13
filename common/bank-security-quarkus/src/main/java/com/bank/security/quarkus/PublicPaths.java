package com.bank.security.quarkus;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Пути, доступные без токена: {@code bank.security.public-paths} (SPEC §4.6); если настройка не задана — {@code /q/**}.
 *
 * <p>{@code /q/**} — именно значение по умолчанию: заданный список его заменяет. Эндпоинты {@code /q/health},
 * {@code /q/metrics} и т. п. обслуживаются маршрутами Vert.x в обход JAX-RS-фильтра, поэтому на них фильтр не влияет;
 * правило нужно для ресурсов JAX-RS, оказавшихся под этим префиксом.
 *
 * <p>Элемент конфигурации: {@code /a/**} (любой метод) или {@code GET:/a/**} (только GET).
 * В паттерне: {@code *} — любые символы внутри одного сегмента, {@code ?} — один символ, {@code **} — любое число
 * сегментов (в том числе ни одного), {@code {id}} и {@code {id:regex}} — один сегмент. Неверный элемент —
 * {@link IllegalArgumentException} (сервис не стартует). Паттерн {@code /**} запрещён: он отменил бы запрет по умолчанию.
 *
 * <p>Путь сопоставляется в том виде, в каком его видит JAX-RS: относительно базового URI
 * ({@code quarkus.http.root-path} и {@code quarkus.rest.path} в него не входят), с декодированными символами.
 * Один завершающий {@code /} игнорируется (маршрутизатор Quarkus тоже считает {@code /a/} и {@code /a} одним ресурсом).
 *
 * <p><b>Запрет по умолчанию распространяется и на «странные» пути:</b> если путь не в каноническом виде
 * ({@code //}, сегменты {@code .} и {@code ..}, {@code ;}, {@code %}, {@code \}, управляющие символы), он никогда не считается
 * публичным — иначе {@code /public/../admin} мог бы пройти как {@code /public/**}, а маршрутизатор отправил бы его в {@code /admin}.
 */
public final class PublicPaths {

    /** Публичные пути, если {@code bank.security.public-paths} не задан (или пуст). Заданный список заменяет его. */
    static final List<String> DEFAULT = List.of("/q/**");
    private static final Set<String> HTTP_METHODS =
            Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE");

    private final List<Entry> entries;
    private final List<String> patterns;

    private PublicPaths(List<Entry> entries, List<String> patterns) {
        this.entries = Collections.unmodifiableList(entries);
        this.patterns = Collections.unmodifiableList(patterns);
    }

    /**
     * @param configured элементы {@code bank.security.public-paths}; {@code null} и пустые строки пропускаются;
     *                   если значимых элементов нет — действует {@link #DEFAULT}
     * @throws IllegalArgumentException элемент не разобран
     */
    public static PublicPaths of(Collection<String> configured) {
        List<String> described = new ArrayList<>();
        if (configured != null) {
            for (String raw : configured) {
                if (raw != null && !raw.isBlank()) {
                    described.add(raw.trim());
                }
            }
        }
        if (described.isEmpty()) {
            described.addAll(DEFAULT);
        }
        List<Entry> entries = new ArrayList<>();
        for (String entry : described) {
            entries.add(parse(entry));
        }
        return new PublicPaths(entries, described);
    }

    /**
     * @param httpMethod HTTP-метод запроса
     * @param path       путь запроса (относительно базового URI, декодированный)
     * @return {@code true}, если запрос разрешено выполнять без токена
     */
    public boolean matches(String httpMethod, String path) {
        List<String> segments = canonicalSegments(path);
        if (segments == null) {
            return false; // не каноническая форма — не публичный
        }
        String method = httpMethod == null ? "" : httpMethod.toUpperCase(Locale.ROOT);
        for (Entry entry : entries) {
            if (entry.method != null && !entry.method.equals(method)) {
                continue;
            }
            if (matchSegments(entry.segments, 0, segments, 0)) {
                return true;
            }
        }
        return false;
    }

    /** Действующие паттерны в исходном виде — для диагностики и тестов. */
    public List<String> patterns() {
        return patterns;
    }

    // ── разбор паттернов ────────────────────────────────────────────────────

    private static Entry parse(String entry) {
        String method = null;
        String pattern = entry;
        int colon = entry.indexOf(':');
        // «МЕТОД:ПАТТЕРН»; двоеточие внутри паттерна ({id:\d+}) не трогаем: перед ним не только буквы
        if (colon > 0 && entry.substring(0, colon).chars().allMatch(Character::isLetter)) {
            method = entry.substring(0, colon).toUpperCase(Locale.ROOT);
            pattern = entry.substring(colon + 1).trim();
            if (!HTTP_METHODS.contains(method)) {
                throw new IllegalArgumentException(
                        "bank.security.public-paths: unknown HTTP method in entry '" + entry + "'");
            }
        }
        if (!pattern.startsWith("/")) {
            throw new IllegalArgumentException(
                    "bank.security.public-paths: path must start with '/' in entry '" + entry + "'");
        }
        List<Matcher> segments = new ArrayList<>();
        String body = pattern.substring(1);
        if (body.endsWith("/")) {
            body = body.substring(0, body.length() - 1); // один завершающий «/» не значим
        }
        if (!body.isEmpty()) {
            for (String token : body.split("/", -1)) {
                if (token.isEmpty()) {
                    throw new IllegalArgumentException(
                            "bank.security.public-paths: empty path segment in entry '" + entry + "'");
                }
                segments.add(token.equals("**") ? Matcher.ANY_DEPTH : segmentMatcher(token, entry));
            }
        }
        if (!segments.isEmpty() && segments.stream().allMatch(m -> m == Matcher.ANY_DEPTH)) {
            throw new IllegalArgumentException(
                    "bank.security.public-paths: '/**' would make every endpoint public (entry '" + entry + "')");
        }
        return new Entry(method, segments);
    }

    private static Matcher segmentMatcher(String token, String entry) {
        StringBuilder regex = new StringBuilder();
        int i = 0;
        while (i < token.length()) {
            char c = token.charAt(i);
            if (c == '*') {
                regex.append("[^/]*");
                i++;
            } else if (c == '?') {
                regex.append("[^/]");
                i++;
            } else if (c == '{') {
                int end = closingBrace(token, i);
                if (end < 0) {
                    throw new IllegalArgumentException(
                            "bank.security.public-paths: unbalanced '{' in entry '" + entry + "'");
                }
                String variable = token.substring(i + 1, end);
                int colon = variable.indexOf(':');
                if (colon < 0) {
                    regex.append("[^/]+");
                } else {
                    regex.append("(?:").append(variable.substring(colon + 1)).append(')');
                }
                i = end + 1;
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
                i++;
            }
        }
        try {
            return new Matcher(Pattern.compile(regex.toString()));
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException(
                    "bank.security.public-paths: invalid regular expression in entry '" + entry + "'");
        }
    }

    private static int closingBrace(String token, int open) {
        int depth = 0;
        for (int i = open; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    // ── сопоставление ───────────────────────────────────────────────────────

    /** Сегменты пути или {@code null}, если путь не в каноническом виде. */
    private static List<String> canonicalSegments(String path) {
        if (path == null || path.isEmpty() || path.charAt(0) != '/') {
            return null;
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == ';' || c == '%' || c == '\\' || c < 0x20 || c == 0x7f) {
                return null;
            }
        }
        String body = path.substring(1);
        if (body.endsWith("/")) {
            body = body.substring(0, body.length() - 1);
        }
        if (body.isEmpty()) {
            return List.of();
        }
        List<String> segments = new ArrayList<>();
        for (String segment : body.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return null;
            }
            segments.add(segment);
        }
        return segments;
    }

    private static boolean matchSegments(List<Matcher> pattern, int p, List<String> path, int s) {
        if (p == pattern.size()) {
            return s == path.size();
        }
        Matcher current = pattern.get(p);
        if (current == Matcher.ANY_DEPTH) {
            for (int k = s; k <= path.size(); k++) {
                if (matchSegments(pattern, p + 1, path, k)) {
                    return true;
                }
            }
            return false;
        }
        return s < path.size() && current.matches(path.get(s)) && matchSegments(pattern, p + 1, path, s + 1);
    }

    private record Entry(String method, List<Matcher> segments) {
    }

    private static final class Matcher {

        static final Matcher ANY_DEPTH = new Matcher(null);

        private final Pattern regex;

        Matcher(Pattern regex) {
            this.regex = regex;
        }

        boolean matches(String segment) {
            return regex.matcher(segment).matches();
        }
    }
}

