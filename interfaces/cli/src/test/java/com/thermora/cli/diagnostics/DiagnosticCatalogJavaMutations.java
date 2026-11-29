package com.thermora.cli.diagnostics;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class DiagnosticCatalogJavaMutations {
    private DiagnosticCatalogJavaMutations() {
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> erasedDetails(Map<?, ?> details) {
        return (Map<String, String>) details;
    }

    static <T> List<Runnable> setMutations(Set<T> set, T present, T rejected) {
        return List.of(
                set::clear,
                () -> set.add(rejected),
                () -> set.remove(present),
                () -> {
                    var iterator = set.iterator();
                    iterator.next();
                    iterator.remove();
                }
        );
    }

    static List<Runnable> mapMutations(Map<String, String> map) {
        return List.of(
                () -> map.put("cell", "changed"),
                () -> map.remove("cell"),
                map::clear,
                () -> map.entrySet().iterator().next().setValue("changed"),
                () -> map.keySet().remove("cell"),
                () -> map.values().remove("AC12,AC25"),
                () -> map.entrySet().remove(Map.entry("cell", "AC12,AC25"))
        );
    }
}
