package io.plotnik.piserver.freewriting;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.plotnik.piserver.common.OpResult;
import io.plotnik.piserver.config.FwConfig;
import io.plotnik.piserver.freewriting.dao.FwDate;
import io.plotnik.piserver.freewriting.dao.FwNote;
import io.plotnik.piserver.freewriting.dao.FwTag;
import io.plotnik.piserver.freewriting.dao.UpdateTagsRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.PostConstruct;


/// Serves the freewriting archive under `/fw`.
///
/// A calendar date ties together three pieces of a note. The archive index supplies
/// its file path, the file supplies its text, and the tag catalog supplies its tags.
/// Loading the index at startup lets a request go straight to the file for its date.
/// Named searches also use the archive's list of dated files.
@RestController
@RequestMapping("/fw")
public class FwController {

    private static final Logger log = LoggerFactory.getLogger(FwController.class);

    @Autowired
    private FwConfig fwConfig;

    @Value("${freewriting.path}")
    private String fwPath;

    @Value("${freewriting.tags}")
    private String tagsPath;

    @Value("${freewriting.patterns}")
    private String patternsFolder;

    /// Archive discovered during the most recent successful scan.
    Freewriting fw;

    /// Named searches bound to the dated files available when the patterns were loaded.
    SearchPatterns searchPatterns;

    /// Index used to locate a note file by its calendar date.
    Map<LocalDate, FwDate> fmap = new HashMap<>();

    @Autowired
    TagCat tagCat;

    /// Loads the archive before constructing searches that depend on its dates.
    /// The final step checks the stored tag assignments. A thrown exception ends
    /// the sequence and is reported here so initialization can return.
    @PostConstruct
    public void init() {
        try {
            reloadNotes();
            reloadPatterns();
            reloadTags();

        } catch (Exception e) {
            if (e instanceof FwException) {
                log.warn("[FW Exception] " + e.getMessage());
            } else {
                e.printStackTrace();
            }
        }
    }

    /// Repeats the startup loading sequence on demand. The reported count comes
    /// from the new archive. The tag check reports failures through its own result,
    /// which this endpoint does not propagate.
    ///
    /// @return the note count on success, or the message from a thrown exception
    @GetMapping(value = "/reloadNotes")
    @Operation(
        summary = "Reload the freewriting archive",
        description = "Scans the note directory, reloads tag definitions and saved searches, then checks the tag"
            + " store. The returned count covers the notes found during the scan. Use GET /fw/reloadTags"
            + " to see the tag check result.")
    public OpResult reloadFwNotes() {
        try {
            reloadNotes();
            reloadPatterns();
            reloadTags();
            
            return new OpResult(true, fw.getFWDates().size() + " notes loaded");

        } catch (Exception e) {
            return new OpResult(false, e.getMessage());
        }
    }

    /// Scans the configured directory and indexes each discovered file by date.
    /// A later scan replaces entries for dates it encounters and retains entries
    /// for dates absent from that scan. The tag definitions are loaded last.
    ///
    /// @throws FwException if the archive or tag catalog reports a loading error
    /// @throws IOException if a required file cannot be read
    void reloadNotes() throws FwException, IOException {
        fw = new Freewriting(new File(fwConfig.path().resolve(fwPath).toString()));
        log.info("[SUCCESS] " + fw.getFWDates().size() + " notes loaded");

        for (FwDate w : fw.getFWDates()) {
            fmap.put(w.getDate(), w);
        }

        tagCat.loadTagDefinitions(fwConfig.path().resolve(tagsPath).toString());
    }

    /// Binds the configured search patterns to the current archive. The pattern
    /// loader receives the `.state` directory under the configured base path.
    ///
    /// @throws FwException if the search patterns cannot be loaded
    void reloadPatterns() throws FwException {
        searchPatterns = new SearchPatterns(fwConfig.path().resolve(patternsFolder).toString(), fw.fdates, fwConfig.path().resolve(".state").toString());
    }

    /// Looks up one day of writing. An invalid date and a date missing from the
    /// index both produce an empty note, so the response has the same shape.
    ///
    /// @param datestr calendar date in `yyyy-MM-dd` format
    /// @return the requested note, or an empty note if the lookup fails
    @GetMapping()
    @Operation(
        summary = "Read a note by date",
        description = "Returns the text, display date, and tags for one day of writing. A missing, malformed, or"
            + " unindexed date yields an empty note.")
    public FwNote getNote(
        @Parameter(description = "Calendar date in yyyy-MM-dd format, for example 2025-03-14.") @RequestParam(name = "d", defaultValue = "") String datestr)
    {
        try {
            LocalDate d = FwDate.parse(datestr);

            FwNote result = loadNoteByDate(d);
            if (result == null) {
                result = new FwNote();
            }
            return result;

        } catch (DateTimeParseException e) {
            e.printStackTrace();
            return new FwNote();
        }

    }

    /// Reads an indexed file on demand, then adds its display date and tags.
    /// If the file read fails, the method returns the newly allocated note
    /// before those fields have been populated.
    ///
    /// @param d date to look up in the archive index
    /// @return the note, or `null` if the index has no entry for the date
    FwNote loadNoteByDate(LocalDate d) {
        FwDate w = fmap.get(d);
        if (w == null) {
            return null;
        }

        FwNote res = new FwNote();
        try {
            res.setText(Files.readString(Paths.get(w.getPath().getPath())));
            res.setDateStr(Freewriting.nameFormat(d));
            res.setTags(tagCat.getNoteTags(d));

        } catch (IOException e) {
            e.printStackTrace();
        }
        return res;
    }

    /// Collects one season of writing into a single Markdown document.
    /// Winter belongs to the year in which it ends, so its first heading can
    /// come from the preceding December. Walking the calendar in order also
    /// lets us skip days without entries and preserve each note's original text.
    ///
    /// @param year season year (1–9999)
    /// @param season 1 for winter, 2 for spring, 3 for summer, or 4 for autumn
    /// @return the dated sections in chronological order, or an empty document
    /// @throws IOException if an indexed note cannot be read
    @GetMapping(value = "/season({year},{season})", produces = "text/markdown;charset=UTF-8")
    @Operation(summary = "Export a season as Markdown",
        description = "Returns one dated heading per note, earliest first. Winter begins in December of the previous year.")
    public String getSeason(
            @Parameter(description = "Year in which the season ends.") @PathVariable("year") int year,
            @Parameter(description = "1 = winter, 2 = spring, 3 = summer, 4 = autumn.") @PathVariable("season") int season)
            throws IOException {
        if (year < 1 || year > 9999 || season < 1 || season > 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected year 1–9999 and season 1–4");
        }

        LocalDate start = switch (season) {
            case 1 -> LocalDate.of(year - 1, 12, 1);
            case 2 -> LocalDate.of(year, 3, 1);
            case 3 -> LocalDate.of(year, 6, 1);
            default -> LocalDate.of(year, 9, 1);
        };
        LocalDate end = start.plusMonths(3);
        StringBuilder markdown = new StringBuilder();
        for (LocalDate day = start; day.isBefore(end); day = day.plusDays(1)) {
            FwDate note = fmap.get(day);
            if (note != null) {
                if (!markdown.isEmpty()) {
                    if (markdown.charAt(markdown.length() - 1) != '\n') {
                        markdown.append('\n');
                    }
                    markdown.append('\n');
                }
                markdown.append("### ").append(Freewriting.nameFormat(day)).append("\n\n");
                markdown.append(Files.readString(note.getPath().toPath()));
            }
        }
        return markdown.toString();
    }

    /// Lists the dates associated with a tag in catalog order. Each date is
    /// formatted for use as the `d` parameter of the single-note endpoint.
    ///
    /// @param tag tag name to look up
    /// @return formatted dates of notes carrying the tag
    @GetMapping(value = "/{tag:(?!season\\([^,()]+,[^,()]+\\)$).+}")
    @Operation(
        summary = "List note dates for a tag",
        description = "Returns dates in yyyy-MM-dd format. Pass a returned date as the d parameter to GET /fw to"
            + " read that note.")
    public List<String> getNotesByTag(
        @Parameter(description = "Tag name whose note dates to retrieve.") @PathVariable String tag)
    {
        List<String> result = new ArrayList<>();
        List<LocalDate> dates = tagCat.getDatesByTag(tag);
        for (LocalDate d: dates) {
            result.add(FwDate.format(d));
        }
        return result;
    }

    /// Lists tag names matching the supplied filter. Omitting `f` passes an
    /// empty filter to the catalog.
    ///
    /// @param filterstr filter applied to tag names
    /// @return matching tag names
    @GetMapping(value = "/tags")
    @Operation(
        summary = "Search tag names",
        description = "Matches the filter against tag names and aliases. Omit the filter to browse the full list.")
    public List<String> getFilteredTags(
            @Parameter(description = "Substring to match against tag names and aliases.") @RequestParam(name = "f", defaultValue = "") String filterstr) {
        return tagCat.getFilteredTags(filterstr);
    }

    /// Selects tags by category and includes their configured URLs when available.
    ///
    /// @param cat category name, an empty string for uncategorized tags, or `*` for all tags
    /// @return tags selected from the catalog
    @GetMapping(value = "/ctags")
    @Operation(
        summary = "List tags by category",
        description = "Returns tags in the selected category, including their URLs when available. Omit the"
            + " category to browse uncategorized tags.")
    public List<FwTag> getTagsByCategory(
            @Parameter(description = "Category name, an empty value for uncategorized tags, or * for all tags.") @RequestParam(name = "c", defaultValue = "") String cat) {
        return tagCat.getTagsByCategory(cat);
    }

    /// Collects the categories associated with tag names present in the store.
    ///
    /// @return distinct category names in sorted order
    @GetMapping(value = "/cats")
    @Operation(
        summary = "List tag categories",
        description = "Returns the distinct categories used by stored tags in sorted order. Pass a category name"
            + " to GET /fw/ctags to list its tags.")
    public List<String> getCategories() {
        return tagCat.getCategories();
    }

    /// Checks the stored note-to-tag mapping through the tag catalog.
    ///
    /// @return the catalog result, or a failure containing its exception message
    @GetMapping(value = "/reloadTags")
    @Operation(
        summary = "Check stored tag assignments",
        description = "Validates the SQLite store used for note-to-tag assignments. A failed check returns an"
            + " unsuccessful operation result with the error message.")
    public OpResult reloadTags() {
        try {
            return tagCat.loadNoteToTagsMapping();
            
        } catch (FwException e) {
            System.out.println("[ERROR] " + e.getMessage());
            return new OpResult(false, e.getMessage());
        }
    }

    /// Replaces the tags assigned to one note. Parsing the date and checking the
    /// archive index first keeps an invalid request from reaching the tag store.
    ///
    /// @param req note date and replacement tag names
    /// @return the update result, including a failure for an invalid date or unknown note
    @Operation(
        summary = "Replace a note’s tags",
        description = "Supply the note date in d and the complete replacement list in newTags. An invalid date or"
            + " a date missing from the archive index returns a failure before any tags are written.")
    @PostMapping(value = "/updateNoteTags")
    public OpResult updateNoteTags(@RequestBody UpdateTagsRequest req)
    {
        LocalDate date = null;
        try {
            date = FwDate.parse(req == null ? null : req.getD());
        } catch (DateTimeParseException e) {
            return new OpResult(false, "Invalid date format");
        }
        if (fmap.get(date) == null) {
            return new OpResult(false, "Unknown note");
        }

        return tagCat.updateNoteTags(date, req.getNewTags());
    }

    /// Lists the titles that clients can pass to the named-search endpoint.
    ///
    /// @return available search pattern titles
    @GetMapping(value = "/patterns")
    @Operation(
        summary = "List saved searches",
        description = "Returns the configured search titles. Pass a title as the p parameter to GET"
            + " /fw/findPattern to run that search.")
    public List<String> getPatterns() {
        return searchPatterns.getPatterns();
    }

    /// Runs the saved search selected by title against the archive.
    ///
    /// @param pattern title of a configured search pattern
    /// @return matching note dates, or an empty list for an unknown title
    @Operation(
        summary = "Run a saved search",
        description = "Returns distinct matching note dates, newest first. An unknown title yields an empty list.")
    @GetMapping(value = "/findPattern")
    public List<String> findPattern(
        @Parameter(description = "Saved search title returned by GET /fw/patterns.") @RequestParam(name = "p") String pattern)
    {
        return searchPatterns.findPattern(pattern);
    }
 }
