package io.plotnik.piserver.freewriting;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.plotnik.piserver.config.FwConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SearchPatternsTest {
    @TempDir Path root;

    @Test void controllerPersistsOrderOutsideDeploymentAndReloadsIt() throws Exception {
        Path definitions = Files.createDirectory(root.resolve("patterns"));
        Files.writeString(definitions.resolve("first.json"), "{\"title\":\"First\"}");
        Files.writeString(definitions.resolve("second.json"), "{\"title\":\"Second\"}");
        FwConfig config = mock(FwConfig.class);
        when(config.path()).thenReturn(root);
        FwController controller = new FwController();
        ReflectionTestUtils.setField(controller, "fwConfig", config);
        ReflectionTestUtils.setField(controller, "patternsFolder", "patterns/");
        controller.fw = mock(Freewriting.class);
        controller.fw.fdates = List.of();

        controller.reloadPatterns();
        assertFalse(Files.exists(root.resolve(".state")));
        assertEquals(List.of(), controller.searchPatterns.findPattern("Second"));
        Path saved = root.resolve(".state/fw-patterns-sort.json");
        assertTrue(Files.isRegularFile(saved));
        assertTrue(Files.readString(saved).contains("Second"));

        // A saved epoch timestamp exceeds the range of an int comparator.
        Files.writeString(saved, "{\"First\":0,\"Second\":2147483648}");
        controller.reloadPatterns();
        assertEquals(List.of("Second", "First"), controller.getPatterns());
        assertEquals(2147483648L, controller.searchPatterns.sortingOrder.get("Second"));
    }
}
