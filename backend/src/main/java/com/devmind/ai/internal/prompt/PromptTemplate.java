package com.devmind.ai.internal.prompt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One parsed template file: {@code {{name}}} values and {@code {{#name}}...{{/name}}} sections, nothing else. A
 * section tag alone on its line takes the whole line with it, so sections don't leave blank lines. Any other use of
 * a double opening brace is a syntax error, found at startup.
 *
 * <p>Values are substituted in one pass and never re-parsed, so a value containing {@code {{x}}} stays literal text.
 */
final class PromptTemplate {

    private static final Pattern TAG = Pattern.compile("\\{\\{([#/]?)([A-Za-z][A-Za-z0-9]*)}}");

    private final List<Node> nodes;
    private final Set<String> names;

    private PromptTemplate(List<Node> nodes, Set<String> names) {
        this.nodes = nodes;
        this.names = names;
    }

    /**
     * Parses {@code source}.
     *
     * @param origin names the file in error messages
     * @throws IllegalArgumentException on a malformed tag or an unbalanced section
     */
    static PromptTemplate parse(String source, String origin) {
        Deque<List<Node>> open = new ArrayDeque<>();
        Deque<String> openNames = new ArrayDeque<>();
        List<Node> root = new ArrayList<>();
        open.push(root);
        Set<String> names = new LinkedHashSet<>();
        Matcher tag = TAG.matcher(source);
        int cursor = 0;
        while (tag.find()) {
            String kind = tag.group(1);
            String name = tag.group(2);
            int textEnd = tag.start();
            int next = tag.end();
            if (!kind.isEmpty()) {
                int lineStart = source.lastIndexOf('\n', tag.start() - 1) + 1;
                int newline = source.indexOf('\n', tag.end());
                int lineEnd = newline < 0 ? source.length() : newline;
                if (lineStart >= cursor
                        && source.substring(lineStart, tag.start()).isBlank()
                        && source.substring(tag.end(), lineEnd).isBlank()) {
                    textEnd = lineStart;
                    next = newline < 0 ? source.length() : newline + 1;
                }
            }
            addText(open.getFirst(), source.substring(cursor, textEnd), origin);
            cursor = next;
            names.add(name);
            switch (kind) {
                case "#" -> {
                    List<Node> body = new ArrayList<>();
                    open.getFirst().add(new Section(name, body));
                    open.push(body);
                    openNames.push(name);
                }
                case "/" -> {
                    if (openNames.isEmpty() || !openNames.peek().equals(name)) {
                        throw new IllegalArgumentException(origin + ": {{/" + name + "}} closes no open section");
                    }
                    openNames.pop();
                    open.pop();
                }
                default -> open.getFirst().add(new Variable(name));
            }
        }
        addText(open.getFirst(), source.substring(cursor), origin);
        if (!openNames.isEmpty()) {
            throw new IllegalArgumentException(origin + ": section {{#" + openNames.peek() + "}} is never closed");
        }
        return new PromptTemplate(List.copyOf(root), Collections.unmodifiableSet(names));
    }

    /** Every variable and section name the template refers to. */
    Set<String> names() {
        return names;
    }

    /**
     * Renders with {@code vars} as the outer scope.
     *
     * @param escape applied to every substituted value
     * @throws IllegalArgumentException on a missing variable or a value of the wrong type
     */
    String render(Map<String, ?> vars, Set<String> allowed, UnaryOperator<String> escape) {
        Deque<Map<String, ?>> scopes = new ArrayDeque<>();
        scopes.push(vars);
        StringBuilder out = new StringBuilder();
        render(nodes, scopes, allowed, escape, out);
        return out.toString();
    }

    private static void render(
            List<Node> nodes,
            Deque<Map<String, ?>> scopes,
            Set<String> allowed,
            UnaryOperator<String> escape,
            StringBuilder out) {
        for (Node node : nodes) {
            switch (node) {
                case Text text -> out.append(text.text());
                case Variable variable ->
                    out.append(escape.apply(scalar(variable.name(), lookup(variable.name(), scopes))));
                case Section section -> {
                    Object value = lookup(section.name(), scopes);
                    switch (value) {
                        case List<?> items -> {
                            for (Object item : items) {
                                scopes.push(item(section.name(), item, allowed));
                                render(section.body(), scopes, allowed, escape, out);
                                scopes.pop();
                            }
                        }
                        case CharSequence text -> {
                            if (!text.isEmpty()) {
                                render(section.body(), scopes, allowed, escape, out);
                            }
                        }
                        case Boolean flag -> {
                            if (flag) {
                                render(section.body(), scopes, allowed, escape, out);
                            }
                        }
                        default ->
                            throw new IllegalArgumentException(
                                    "section '" + section.name() + "' needs a list, a string or a boolean, not "
                                            + value.getClass().getSimpleName());
                    }
                }
            }
        }
    }

    private static Map<String, ?> item(String section, Object item, Set<String> allowed) {
        if (!(item instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("items of section '" + section + "' must be maps");
        }
        for (Object key : map.keySet()) {
            if (!(key instanceof String name) || !allowed.contains(name)) {
                throw new IllegalArgumentException(
                        "an item of section '" + section + "' has '" + key + "', which the template never uses");
            }
        }
        @SuppressWarnings("unchecked") // keys were just checked to be strings
        Map<String, ?> scope = (Map<String, ?>) map;
        return scope;
    }

    private static Object lookup(String name, Deque<Map<String, ?>> scopes) {
        for (Map<String, ?> scope : scopes) {
            if (scope.containsKey(name)) {
                Object value = scope.get(name);
                if (value == null) {
                    break;
                }
                return value;
            }
        }
        throw new IllegalArgumentException("missing template variable '" + name + "'");
    }

    private static String scalar(String name, Object value) {
        return switch (value) {
            case CharSequence text -> text.toString();
            case Integer number -> number.toString();
            case Long number -> number.toString();
            case Boolean flag -> flag.toString();
            default ->
                throw new IllegalArgumentException("variable '" + name + "' needs a string, number or boolean, not "
                        + value.getClass().getSimpleName());
        };
    }

    private static void addText(List<Node> target, String text, String origin) {
        if (text.contains("{{")) {
            throw new IllegalArgumentException(origin + ": malformed tag near '"
                    + text.substring(text.indexOf("{{"), Math.min(text.length(), text.indexOf("{{") + 20)) + "'");
        }
        if (!text.isEmpty()) {
            target.add(new Text(text));
        }
    }

    private sealed interface Node permits Text, Variable, Section {}

    private record Text(String text) implements Node {}

    private record Variable(String name) implements Node {}

    private record Section(String name, List<Node> body) implements Node {}
}
