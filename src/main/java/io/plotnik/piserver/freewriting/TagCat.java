package io.plotnik.piserver.freewriting;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import io.plotnik.piserver.common.OpResult;
import io.plotnik.piserver.freewriting.dao.FwTag;

/** SQLite owns the catalog and memberships; Markdown only enriches canonical names. */
@Service
public class TagCat {
    private final KeywordStore store;
    private record Definitions(Map<String, String> urls, Map<String, Set<String>> categories) {}
    private volatile Definitions definitions = new Definitions(Map.of(), Map.of());

    public TagCat(KeywordStore store) { this.store = store; }

    public List<String> getFilteredTags(String filter) { return store.filtered(filter); }

    public OpResult updateNoteTags(LocalDate date, List<String> names) {
        try {
            store.replace(date, names);
            return new OpResult(true);
        } catch (RuntimeException e) {
            return new OpResult(false, "Cannot update keywords: " + e.getMessage());
        }
    }

    public OpResult loadNoteToTagsMapping() throws FwException {
        try {
            store.validate();
            return new OpResult(true);
        } catch (RuntimeException e) {
            throw new FwException(e.getMessage());
        }
    }

    public Set<FwTag> getNoteTags(LocalDate date) {
        Definitions d = definitions;
        return store.noteTags(date).stream().map(n -> new FwTag(n, d.urls.get(n)))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public void loadTagDefinitions(String folder) throws IOException, FwException {
        Map<String, String> urls = new HashMap<>();
        Map<String, Set<String>> categories = new HashMap<>();
        Path path = Path.of(folder);
        if (Files.exists(path)) {
            try (var files = Files.list(path)) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(p -> p.toString().endsWith(".md")).sorted().toList()) {
                    String filename = file.getFileName().toString();
                    String name = KeywordNames.required(filename.substring(0, filename.length() - 3));
                    for (String line : Files.readAllLines(file)) {
                        String value = line.trim();
                        if (value.isEmpty()) continue;
                        if (value.startsWith("#")) {
                            String category = value.substring(1).trim();
                            if (!category.isEmpty()) categories.computeIfAbsent(name, k -> new TreeSet<>()).add(category);
                        } else {
                            String previous = urls.putIfAbsent(name, value);
                            if (previous != null && !previous.equals(value))
                                throw new FwException("Conflicting URLs for normalized keyword: " + name);
                        }
                    }
                }
            }
        }
        categories.replaceAll((n, values) -> Set.copyOf(values));
        definitions = new Definitions(Map.copyOf(urls), Map.copyOf(categories));
    }

    public List<FwTag> getTagsByCategory(String category) {
        Definitions d = definitions;
        return store.names().stream().filter(n -> {
            Set<String> cats = d.categories.getOrDefault(n, Set.of());
            return "*".equals(category) || (category == null || category.isEmpty() ? cats.isEmpty() : cats.contains(category));
        }).map(n -> new FwTag(n, d.urls.get(n))).toList();
    }

    List<FwTag> getTagsWithoutCategory() { return getTagsByCategory(""); }
    List<FwTag> getAllTags() { return getTagsByCategory("*"); }

    public List<String> getCategories() {
        Definitions d = definitions;
        return store.names().stream().flatMap(n -> d.categories.getOrDefault(n, Set.of()).stream())
                .distinct().sorted().toList();
    }

    public List<LocalDate> getDatesByTag(String tag) { return store.dates(tag); }
}
