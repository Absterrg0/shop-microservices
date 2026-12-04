package com.example.shop.ops;

import java.util.List;
import java.util.Map;

/** Reads values out of JSON decoded into maps and lists, returning null or empty when a path is missing. */
final class Tree {

    private Tree() {
    }

    static Object at(Object node, String... path) {
        Object current = node;
        for (String key : path) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(key);
        }
        return current;
    }

    static String str(Object node, String... path) {
        Object value = at(node, path);
        return value == null ? null : value.toString();
    }

    static int num(Object node, String... path) {
        return at(node, path) instanceof Number number ? number.intValue() : 0;
    }

    static Integer optionalNum(Object node, String... path) {
        return at(node, path) instanceof Number number ? number.intValue() : null;
    }

    static boolean bool(Object node, String... path) {
        return Boolean.TRUE.equals(at(node, path));
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object node, String... path) {
        Object value = at(node, path);
        if (value instanceof List<?> list) {
            return (List<Object>) list;
        }
        // Eureka returns a single object instead of a one-element array.
        return value instanceof Map<?, ?> ? List.of(value) : List.of();
    }
}
