package io.plotnik.piserver;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class PiServerApplicationTests {

    private static final java.nio.file.Path keywords = fixture();

    private static java.nio.file.Path fixture() {
        try {
            return io.plotnik.piserver.freewriting.KeywordFixture.create(
                java.nio.file.Files.createTempDirectory("pi-server-context-")).getParent();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    @org.springframework.test.context.DynamicPropertySource
    static void database(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("freewriting.keywords", keywords::toString);
    }

    @org.junit.jupiter.api.AfterAll
    static void cleanup() throws Exception {
        java.nio.file.Files.deleteIfExists(keywords.resolve("diary.sqlite3"));
        java.nio.file.Files.deleteIfExists(keywords);
    }


    @Autowired
    private MockMvc mvc;

    @Test
    void contextLoads() {
    }

    @Test
    void healthEndpointWorks() throws Exception {
        mvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void openApiDocumentIncludesApplicationEndpoints() throws Exception {
        mvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.paths['/books']").exists());
    }

    @Test
    void swaggerUiIsAvailable() throws Exception {
        mvc.perform(get("/swagger-ui/index.html"))
            .andExpect(status().isOk());
    }
}
