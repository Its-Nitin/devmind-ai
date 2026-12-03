package com.devmind.ai.internal.schema;

import com.devmind.ai.OutputSchemas;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link OutputSchemas} by reflection over record components and their Bean Validation constraints. Our own, small
 * generator: the output records are few and simple, and the common library is built on Jackson 2 while this app runs
 * Jackson 3. Component order is declaration order, so the schema text is deterministic and snapshot-testable.
 */
public final class RecordSchemaGenerator implements OutputSchemas {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final Map<Class<?>, String> cache = new ConcurrentHashMap<>();

    @Override
    public String of(Class<? extends Record> type) {
        return cache.computeIfAbsent(type, key -> JSON.writeValueAsString(schema(type)));
    }

    /** The schema as a tree, e.g. for pretty-printed snapshots. */
    public static ObjectNode schema(Class<? extends Record> type) {
        ObjectNode root = NODES.objectNode();
        root.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        root.setAll(objectSchema(type, new HashSet<>()));
        return root;
    }

    private static ObjectNode objectSchema(Class<?> type, Set<Class<?>> path) {
        if (!path.add(type)) {
            throw new IllegalArgumentException("recursive output record " + type.getSimpleName());
        }
        ObjectNode node = NODES.objectNode();
        node.put("type", "object");
        ObjectNode properties = node.putObject("properties");
        ArrayNode required = NODES.arrayNode();
        RecordComponent[] components = type.getRecordComponents();
        if (components == null) {
            throw new IllegalArgumentException(type.getSimpleName() + " isn't a record");
        }
        for (RecordComponent component : components) {
            List<Annotation> constraints =
                    new ArrayList<>(List.of(component.getAccessor().getAnnotations()));
            constraints.addAll(List.of(component.getAnnotatedType().getAnnotations()));
            AnnotatedType annotatedType = component.getAnnotatedType();
            properties.set(component.getName(), valueSchema(annotatedType, constraints, path, component.getName()));
            // All properties are required: the records have no optional fields, and providers' strict modes need it.
            required.add(component.getName());
        }
        node.set("required", required);
        node.put("additionalProperties", false);
        path.remove(type);
        return node;
    }

    private static ObjectNode valueSchema(
            AnnotatedType annotatedType, List<Annotation> constraints, Set<Class<?>> path, String name) {
        Type type = annotatedType.getType();
        Class<?> raw = type instanceof ParameterizedType parameterized
                ? (Class<?>) parameterized.getRawType()
                : type instanceof Class<?> plain ? plain : null;
        if (raw == null) {
            throw new IllegalArgumentException("unsupported type " + type + " for '" + name + "'");
        }
        ObjectNode node = NODES.objectNode();
        if (raw == String.class) {
            node.put("type", "string");
            int min = has(constraints, NotBlank.class) || has(constraints, NotEmpty.class) ? 1 : 0;
            Size size = find(constraints, Size.class);
            if (size != null) {
                min = Math.max(min, size.min());
            }
            if (min > 0) {
                node.put("minLength", min);
            }
            if (size != null && size.max() != Integer.MAX_VALUE) {
                node.put("maxLength", size.max());
            }
            Pattern pattern = find(constraints, Pattern.class);
            if (pattern != null) {
                // Bean Validation matches the whole string; JSON schema patterns search, so anchor them.
                node.put("pattern", "^(?:" + pattern.regexp() + ")$");
            }
        } else if (raw == boolean.class || raw == Boolean.class) {
            node.put("type", "boolean");
        } else if (raw == int.class || raw == Integer.class || raw == long.class || raw == Long.class) {
            node.put("type", "integer");
            Min min = find(constraints, Min.class);
            if (min != null) {
                node.put("minimum", min.value());
            }
            Max max = find(constraints, Max.class);
            if (max != null) {
                node.put("maximum", max.value());
            }
        } else if (raw == List.class && annotatedType instanceof AnnotatedParameterizedType list) {
            node.put("type", "array");
            AnnotatedType element = list.getAnnotatedActualTypeArguments()[0];
            node.set("items", valueSchema(element, List.of(element.getAnnotations()), path, name + "[]"));
            int min = has(constraints, NotEmpty.class) ? 1 : 0;
            Size size = find(constraints, Size.class);
            if (size != null) {
                min = Math.max(min, size.min());
            }
            if (min > 0) {
                node.put("minItems", min);
            }
            if (size != null && size.max() != Integer.MAX_VALUE) {
                node.put("maxItems", size.max());
            }
        } else if (raw.isRecord()) {
            return objectSchema(raw, path);
        } else {
            throw new IllegalArgumentException("unsupported type " + raw.getSimpleName() + " for '" + name + "'");
        }
        return node;
    }

    private static boolean has(List<Annotation> annotations, Class<? extends Annotation> type) {
        return find(annotations, type) != null;
    }

    private static <A extends Annotation> @Nullable A find(List<Annotation> annotations, Class<A> type) {
        for (Annotation annotation : annotations) {
            if (type.isInstance(annotation)) {
                return type.cast(annotation);
            }
        }
        return null;
    }
}
