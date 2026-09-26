package io.plotnik.piserver.books;

import java.nio.file.Files;
import java.nio.file.Path;

import io.plotnik.piserver.config.FwConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(BookController.class)
class BookControllerTests {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private FwConfig fwConfig;

    @TempDir
    Path home;

    @BeforeEach
    void setUp() throws Exception {
        when(fwConfig.path()).thenReturn(home);
        Files.createDirectories(home.resolve("json"));
    }

    @Test
    void readsStoredJsonAndOmitsNullFieldsInResponse() throws Exception {
        Files.writeString(home.resolve("json/books.json"),
            "[{\"title\":\"A book\",\"year\":\"2026\"}]");
        mvc.perform(get("/books"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].title").value("A book"))
            .andExpect(jsonPath("$[0].year").value("2026"))
            .andExpect(jsonPath("$[0].subtitle").doesNotExist());
    }

    @Test
    void malformedStoredJsonPreservesEmptyResponse() throws Exception {
        Files.writeString(home.resolve("json/books.json"), "invalid json");
        mvc.perform(get("/books"))
            .andExpect(status().isOk())
            .andExpect(content().string(""));
    }
}
