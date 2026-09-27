package io.plotnik.piserver.freewriting;

import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TagCatTest {
    @TempDir Path directory;
    TagCat tags;
    Path markdown;

    @BeforeEach void setup() throws Exception {
        Path file = KeywordFixture.create(directory);
        try (Connection c=DriverManager.getConnection("jdbc:sqlite:"+file); Statement s=c.createStatement()) {
            s.execute("INSERT INTO tags(name) VALUES('strasse'),('uncategorized')");
        }
        tags = new TagCat(new KeywordStore(file));
        markdown = Files.createDirectory(directory.resolve("markdown"));
        Files.writeString(markdown.resolve("Straße.md"),"https://example.com\n# One");
        Files.writeString(markdown.resolve("ＳＴＲＡＳＳＥ.md"),"https://example.com\n# Two");
        Files.writeString(markdown.resolve("absent.md"),"https://absent.example\n# Hidden");
        tags.loadTagDefinitions(markdown.toString());
    }

    @Test void enrichesOnlyCanonicalKeywordsAndCombinesCategories() {
        assertEquals(List.of("One","Two"),tags.getCategories());
        assertEquals("strasse",tags.getTagsByCategory("One").getFirst().getName());
        assertEquals("https://example.com",tags.getTagsByCategory("Two").getFirst().getUrl());
        assertEquals(List.of("old","other","uncategorized"),tags.getTagsWithoutCategory().stream().map(t->t.getName()).toList());
        assertNull(tags.getTagsWithoutCategory().getFirst().getUrl());
        assertEquals(List.of("strasse"),tags.getFilteredTags("Straße"));
        assertEquals(4,tags.getAllTags().size());
    }

    @Test void rejectsConflictingUrlsWithoutPublishingPartialDefinitions() throws Exception {
        Files.writeString(markdown.resolve("ＳＴＲＡＳＳＥ.md"),"https://conflict.example\n# Changed");
        assertThrows(FwException.class,()->tags.loadTagDefinitions(markdown.toString()));
        assertEquals(List.of("One","Two"),tags.getCategories());
        Files.delete(markdown.resolve("ＳＴＲＡＳＳＥ.md"));
        Files.writeString(markdown.resolve("Straße.md"),"# Without URL");
        tags.loadTagDefinitions(markdown.toString());
        assertEquals(List.of("Without URL"),tags.getCategories());
        assertNull(tags.getTagsByCategory("Without URL").getFirst().getUrl());
    }
}
