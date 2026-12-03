package io.plotnik.piserver.freewriting;

import java.nio.file.*;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import io.plotnik.piserver.freewriting.dao.FwDate;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class FwControllerTest {
    @TempDir Path directory;
    FwController controller;
    MockMvc mvc;
    KeywordStore store;

    @BeforeEach void setup() throws Exception {
        store = new KeywordStore(KeywordFixture.create(directory));
        controller = new FwController();
        controller.tagCat = new TagCat(store);
        Path note=directory.resolve("note.md");
        Files.writeString(note,"Diary body");
        for (String date : List.of("2026-09-01","2026-09-03")) {
            LocalDate d=LocalDate.parse(date);
            controller.fmap.put(d,new FwDate(d,note.toFile(),false));
        }
        mvc=MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test void preservesReadRoutesAndNullableUrl() throws Exception {
        mvc.perform(get("/fw").param("d","2026-09-01")).andExpect(status().isOk())
            .andExpect(jsonPath("$.text").value("Diary body"))
            .andExpect(jsonPath("$.tags[0].name").value("old"))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("\"url\":null")));
        mvc.perform(get("/fw/tags").param("f","OLD")).andExpect(content().json("[\"old\"]"));
        mvc.perform(get("/fw/old")).andExpect(content().json("[\"2026-09-01\"]"));
        mvc.perform(get("/fw/ctags").param("c","*")).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/fw/cats")).andExpect(content().json("[]"));
        mvc.perform(get("/fw/reloadTags")).andExpect(jsonPath("$.success").value(true));
    }

    @Test void exportsAutumnAsChronologicalMarkdown() throws Exception {
        mvc.perform(get("/fw/season(2026,4)")).andExpect(status().isOk())
            .andExpect(content().contentType("text/markdown;charset=UTF-8"))
            .andExpect(content().string("### 1 сентября вт\n\nDiary body\n\n### 3 сентября чт\n\nDiary body"));
        mvc.perform(get("/fw/season(2026,3)")).andExpect(status().isOk()).andExpect(content().string(""));
        mvc.perform(get("/fw/season(2026,5)")).andExpect(status().isBadRequest());
    }

    @Test void winterSpansDecemberThroughLeapDay() throws Exception {
        for (String date : List.of("2023-11-30", "2023-12-01", "2024-02-29", "2024-03-01")) {
            LocalDate day = LocalDate.parse(date);
            Path file = directory.resolve(date + ".md");
            Files.writeString(file, date + "\n");
            controller.fmap.put(day, new FwDate(day, file.toFile(), false));
        }
        mvc.perform(get("/fw/season(2024,1)")).andExpect(status().isOk()).andExpect(content().string(
            "### 1 декабря пт\n\n2023-12-01\n\n### 29 февраля чт\n\n2024-02-29\n"));
    }

    @Test void preservesMutationShapeAndChecksNoteAndIndexedEntry() throws Exception {
        update("{\"d\":\"2026-09-01\",\"newTags\":[\"NEW\"]}",true);
        assertEquals(List.of("new"),store.noteTags(LocalDate.parse("2026-09-01")));
        update("{\"d\":\"2026-09-01\",\"newTags\":[]}",true);
        update("{\"d\":\"2026-09-01\",\"newTags\":null}",false);
        update("{\"d\":\"2026-09-02\",\"newTags\":[]}",false);
        update("{\"d\":\"2026-09-03\",\"newTags\":[]}",false);
        for(String date:List.of("0000-01-01","2026-02-30","2026-9-01","invalid"))
            update("{\"d\":\""+date+"\",\"newTags\":[]}",false);
        update("{}",false);
    }

    void update(String body,boolean success) throws Exception {
        var result=mvc.perform(post("/fw/updateNoteTags").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(success));
        if(!success) result.andExpect(jsonPath("$.message").isNotEmpty());
    }
}
