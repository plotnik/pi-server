package io.plotnik.piserver.freewriting;

import java.io.File;
import java.time.*;
import java.text.ParseException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.plotnik.piserver.freewriting.dao.FwDate;

/// Indexes dated Markdown files in a [freewriting](https://en.wikipedia.org/wiki/Free_writing) archive.
///
/// A note's filename records its day, month, and weekday. Its location supplies
/// the missing year. The archive root holds current notes, while each season
/// directory begins with a year. December can belong to the preceding year
/// in either location.
///
/// The index pairs each inferred date with its file so callers can find notes
/// without reading their text during the scan.
public class Freewriting {

    private static final Logger log = LoggerFactory.getLogger(Freewriting.class);

    /// Local calendar date captured at startup for year inference and gap detection.
    LocalDate today;

    /// Russian month names in calendar order, in the genitive form used after a day number.
    static List<String> monthNames = Arrays.asList(new String[]{
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"});

    /// One entry per discovered note file, sorted by date after the scan.
    List<FwDate> fdates;

    /// Historical start date of the archive, September 13, 2016.
    LocalDate dbStart;

    /// Earliest date found in the scanned files. The check for missing days begins here.
    LocalDate start;

    Calendar cal = Calendar.getInstance();

    static DateTimeFormatter df = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    static DateTimeFormatter weekDayFormat = DateTimeFormatter.ofPattern("EE", Locale.forLanguageTag("ru"));

    /// Builds the index from the archive root and its immediate season directories.
    ///
    /// Root files are interpreted relative to today. For each season directory,
    /// the year prefix in its name anchors the dates instead. Once the files are
    /// in chronological order, the earliest entry becomes the starting point for
    /// a day-by-day check through today. The first missing day produces a warning
    /// and ends the check. The discovered entries remain available.
    ///
    /// @param home readable archive directory containing at least one note across the scan
    /// @throws FwException if a scan rejects a file or reports a checked parse failure
    Freewriting(File home) throws FwException {
        try {
            today = LocalDate.now();
            dbStart = LocalDate.parse("2016-09-13", df);

            fdates = new ArrayList<>();
            scanFolder(home, today.getYear(), today.getMonthValue());
            File[] hfiles = home.listFiles();
            for (File f : hfiles) {
                if (f.isDirectory()) {
                    scanFolder(f, extractSeasonYear(f.getName()), -1);
                }
            }
            fdates = fdates.stream().sorted(Comparator.comparing(FwDate::getDate))
                    .collect(Collectors.toList());
            start = fdates.get(0).getDate();

            LocalDate date = start;
            while (date.isBefore(today) || date.isEqual(today)) {
                final LocalDate d = date;
                Optional<FwDate> f = fdates.stream()
                        .filter((FwDate it) -> it.getDate().isEqual(d)).findFirst();
                if (f.isEmpty()) {
                    log.warn("Date not found: " + date);
                    break;
                }
                date = date.plusDays(1);
            }

            int count = fdates.size();
            log.info(String.format("%d records loaded from `%s` to `%s`\n",
                    count, nameFormat(start), nameFormat(today)));

        } catch (ParseException e) {
            throw new FwException("[ParseException] " + e.getMessage());
        }
    }

    /// Reads the year prefix of a season directory. For example, a directory
    /// named `2024-зима` supplies 2024 as the base year for its notes.
    ///
    /// @param fname directory name beginning with a decimal year followed by a hyphen
    /// @return the year used to interpret the season's filenames
    int extractSeasonYear(String fname) {
        return Integer.parseInt(fname.substring(0, fname.indexOf('-')));
    }

    /// Adds the dated files directly inside one directory to the index.
    ///
    /// Each file must have the form `DAY MONTH WEEKDAY.md`. The scanner expands
    /// the accepted September and October abbreviations, then combines the day
    /// and month with the year inferred from the directory. Formatting that date
    /// back into a filename checks the weekday as well as the day and month.
    ///
    /// @param dir directory whose immediate files should be indexed
    /// @param year base year for entries in this directory
    /// @param curMonth current month (1–12) for the root, or `-1` for a season
    /// @throws FwException if the extension, filename structure, month name, or formatted date fails validation
    /// @throws ParseException reserved by the method signature for checked parsing failures
    void scanFolder(File dir, int year, int curMonth)
            throws FwException, ParseException {
        log.info("...Scanning folder: " + dir.getPath());

        File[] dirFiles = dir.listFiles();
        for (File f : dirFiles) {
            if (f.isDirectory()) {
                continue;
            }
            if (!(f.getName().endsWith(".md"))) {
                throw new FwException("I EXPECT HOME FOLDER TO CONTAIN ONLY '.md' FILES, FOUND: '" + f.getName() + "'");
            }

            String fileName = f.getName().substring(0, f.getName().length() - 3);
            String[] d = fileName.split(" ");
            if (d.length != 3) {
                throw new FwException("I EXPECT THE FILE NAME TO BE IN 'DAY MONTH WEEKDAY' FORMAT");
            }

            // Older filenames can use shortened forms for September and October.
            switch (d[1]) {
                case "сент":
                    d[1] = "сентября";
                    break;
                case "окт":
                    d[1] = "октября";
                    break;
            }

            int month = monthNames.indexOf(d[1]);
            int day = Integer.parseInt(d[0]);
            if (month == -1) {
                throw new FwException("MONTH NAME MISSPELLED IN FILE: " + fileName);
            }

            String datestr = String.format("%4d-%02d-%02d", handleDecember(year, month, curMonth), (month + 1), day);
            LocalDate date = LocalDate.parse(datestr, df);
            fdates.add(new FwDate(date, f, (curMonth != -1)));

            // Compare against the expanded spelling so abbreviated months pass the same check.
            String nameFormatResult = nameFormat(date);
            String oldName = String.join(" ", d);
            if (!nameFormatResult.equals(oldName)) {
                log.info("Parsed date: " + nameFormatResult);
                log.info("Original file name: " + oldName);

                throw new FwException("I EXPECT THE PARSED DATE AFTER FORMATTING "
                        + "TO BE THE SAME AS THE ORIGINAL FILE NAME");
            }
        }
    }

    /// Formats a date as a filename stem, for example `13 мая сб` (Saturday, May 13).
    /// The scanner uses the same spelling to verify the weekday recorded by the writer.
    ///
    /// @param date calendar date to render
    /// @return day number, Russian month name, and lowercase abbreviated weekday separated by spaces
    static String nameFormat(LocalDate date) {
        String weekDay = weekDayFormat.format(date).toLowerCase();
        return date.getDayOfMonth() + " "
                + monthNames.get(date.getMonthValue() - 1) + " " + weekDay;
    }

    /// Resolves the calendar year for a month in a directory with the given base year.
    ///
    /// January through November use the base year. In a season directory, December
    /// belongs to the preceding year. In the root, December belongs to the base
    /// year only while the current month is also December.
    ///
    /// @param year base year supplied by the directory
    /// @param month zero-based month index from the filename (0–11)
    /// @param curMonth current calendar month (1–12), or `-1` for a season directory
    /// @return calendar year of the note
    int handleDecember(int year, int month, int curMonth) {
        if (month != 11) {
            return year;
        }
        if (curMonth == -1) {
            return year - 1;
        }
        return curMonth == 12 ? year : year - 1;
    }

    /// Returns the archive's dated file entries in the order established by the scan.
    ///
    /// @return the backing list, ordered from earliest to latest after construction
    List<FwDate> getFWDates() {
        return fdates;
    }
}
