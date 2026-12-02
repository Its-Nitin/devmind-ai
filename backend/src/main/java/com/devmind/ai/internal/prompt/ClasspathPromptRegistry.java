package com.devmind.ai.internal.prompt;

import com.devmind.ai.PromptRef;
import com.devmind.ai.PromptRegistry;
import com.devmind.ai.RenderedPrompt;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;

/**
 * {@link PromptRegistry} over {@code classpath:prompts/*.st} (AI-1). Every file is parsed when the bean is created,
 * so a broken template stops startup instead of failing the first chat call.
 *
 * <p>Startup rules: file names are {@code <id>.v<version>.(system|user).st}; each template has both files; a system
 * file has no variables, so the question and repository content can only ever reach the user message (AI-6).
 */
final class ClasspathPromptRegistry implements PromptRegistry {

    static final String LOCATION = "classpath*:prompts/*.st";

    private static final Logger log = LoggerFactory.getLogger(ClasspathPromptRegistry.class);

    private static final Pattern FILE_NAME =
            Pattern.compile("([a-z0-9][a-z0-9-]{0,62})\\.v([1-9][0-9]{0,3})\\.(system|user)\\.st");

    /** {@code <evidence} or {@code </evidence}, any case, with optional spaces. */
    private static final Pattern EVIDENCE_TAG = Pattern.compile("<(\\s*/?\\s*)(evidence)", Pattern.CASE_INSENSITIVE);

    private static final Comparator<PromptRef> ORDER =
            Comparator.comparing(PromptRef::id).thenComparingInt(PromptRef::version);

    private final Map<PromptRef, Pair> templates;

    ClasspathPromptRegistry(ResourcePatternResolver resources) {
        this.templates = load(resources);
        log.info("Loaded {} prompt template(s): {}", templates.size(), templates.keySet());
    }

    @Override
    public RenderedPrompt render(PromptRef ref, Map<String, ?> vars) {
        Pair pair = templates.get(ref);
        if (pair == null) {
            throw new IllegalArgumentException("no prompt template " + ref.id() + " v" + ref.version());
        }
        for (String name : vars.keySet()) {
            if (!pair.names().contains(name)) {
                throw new IllegalArgumentException(
                        "variable '" + name + "' isn't used by prompt " + ref.id() + " v" + ref.version());
            }
        }
        return new RenderedPrompt(
                pair.system().render(vars, pair.names(), ClasspathPromptRegistry::neutralizeEvidenceTags),
                pair.user().render(vars, pair.names(), ClasspathPromptRegistry::neutralizeEvidenceTags),
                ref);
    }

    @Override
    public Set<PromptRef> templates() {
        return templates.keySet();
    }

    /**
     * Turns {@code <evidence} into {@code <evidence_} and {@code </evidence} into {@code </evidence_}, so a value can't
     * open or close an evidence block (AI-6). Everything else is left as it was: the model must see real code.
     */
    static String neutralizeEvidenceTags(String value) {
        return EVIDENCE_TAG.matcher(value).replaceAll("<$1$2_");
    }

    private static Map<PromptRef, Pair> load(ResourcePatternResolver resources) {
        Map<PromptRef, Map<String, PromptTemplate>> parts = new TreeMap<>(ORDER);
        Set<String> seen = new HashSet<>();
        for (Resource resource : resources(resources)) {
            String fileName = String.valueOf(resource.getFilename());
            Matcher name = FILE_NAME.matcher(fileName);
            if (!name.matches()) {
                throw new IllegalStateException("Prompt file '" + fileName
                        + "' must be named <id>.v<version>.system.st or <id>.v<version>.user.st (AI-1)");
            }
            if (!seen.add(fileName)) {
                throw new IllegalStateException("Prompt file '" + fileName + "' is on the classpath twice");
            }
            PromptRef ref = new PromptRef(name.group(1), Integer.parseInt(name.group(2)));
            PromptTemplate template = parse(resource, fileName);
            parts.computeIfAbsent(ref, key -> new HashMap<>()).put(name.group(3), template);
        }
        Map<PromptRef, Pair> pairs = new TreeMap<>(ORDER);
        parts.forEach((ref, files) -> {
            PromptTemplate system = files.get("system");
            PromptTemplate user = files.get("user");
            String label = ref.id() + ".v" + ref.version();
            if (system == null || user == null) {
                throw new IllegalStateException("Prompt " + label + " needs both a .system.st and a .user.st file");
            }
            if (!system.names().isEmpty()) {
                throw new IllegalStateException("Prompt " + label + ".system.st uses " + system.names()
                        + ", but system messages take no variables: input goes in the user message (AI-6)");
            }
            Set<String> names = new HashSet<>(system.names());
            names.addAll(user.names());
            pairs.put(ref, new Pair(system, user, Collections.unmodifiableSet(names)));
        });
        return Collections.unmodifiableMap(pairs);
    }

    private static Resource[] resources(ResourcePatternResolver resources) {
        try {
            return resources.getResources(LOCATION);
        } catch (IOException e) {
            throw new UncheckedIOException("Can't list the prompt templates", e);
        }
    }

    private static PromptTemplate parse(Resource resource, String fileName) {
        String source;
        try {
            source = resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Can't read prompt file " + fileName, e);
        }
        // LF only, whatever the checkout did, and no final newline: the message ends where the text ends.
        String normalized = source.replace("\r\n", "\n").replaceFirst("\n$", "");
        try {
            return PromptTemplate.parse(normalized, fileName);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid prompt template: " + e.getMessage(), e);
        }
    }

    private record Pair(PromptTemplate system, PromptTemplate user, Set<String> names) {}
}
